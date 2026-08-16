#include <jni.h>
#include <android/log.h>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>
#include <poll.h>
#include <unistd.h>
#include <signal.h>
#include <sys/wait.h>
#include <sys/time.h>
#include <sys/prctl.h>
#include <fcntl.h>
#include <errno.h>

extern char **environ;

namespace {

constexpr const char *LOG_TAG = "MaximaEngine";
// 与 init.lisp.template 里的 $maxmath_done 一致。用尖括号包裹是为了不和
// batch() 回显的脚本正文或计算结果撞车。
constexpr const char *SENTINEL = "<<<MAXMATH_DONE>>>";

pid_t g_child = -1;
int g_stdin = -1;
int g_stdout = -1;
int g_stderr = -1;
volatile sig_atomic_t g_cancelled = 0;

// nativeStart 保存的启动参数：子进程被取消/超时/意外退出后按需重启。
std::string g_path;
std::string g_runtime_dir;
std::string g_work_dir;
std::string g_user_dir;
std::string g_init_lisp;
std::string g_lib_dir;
std::string g_ecl_data_dir;
bool g_configured = false;

std::string jstring_to_string(JNIEnv *env, jstring js) {
    if (js == nullptr) return "";
    const char *chars = env->GetStringUTFChars(js, nullptr);
    std::string s = chars ? chars : "";
    if (chars) env->ReleaseStringUTFChars(js, chars);
    return s;
}

long long now_ms() {
    struct timeval tv;
    gettimeofday(&tv, nullptr);
    return static_cast<long long>(tv.tv_sec) * 1000 + tv.tv_usec / 1000;
}

void close_fd(int &fd) {
    if (fd >= 0) {
        close(fd);
        fd = -1;
    }
}

void kill_child() {
    if (g_child > 0) {
        kill(g_child, SIGKILL);
        waitpid(g_child, nullptr, 0);
        g_child = -1;
    }
    close_fd(g_stdin);
    close_fd(g_stdout);
    close_fd(g_stderr);
}

// 构造子进程环境：bin/ 与原生库目录加入 PATH，原生库目录与引擎 lib/
// 加入 LD_LIBRARY_PATH（maxima 依赖 libecl.so），ECLDIR 指向 ECL
// 运行文件（sb-bsd-sockets.fas 等；末尾斜杠是 ECL 的要求），并让
// Maxima 找到打包后的 share 目录。
std::vector<std::string> build_env_overrides() {
    return {
        "PATH=" + g_lib_dir + ":" + g_runtime_dir + "/bin:" +
            (getenv("PATH") ? getenv("PATH") : ""),
        "LD_LIBRARY_PATH=" + g_lib_dir + ":" + g_runtime_dir + "/lib:" + g_runtime_dir + "/bin",
        "MAXIMA_PREFIX=" + g_runtime_dir,
        "MAXIMA_USERDIR=" + g_user_dir,
        "MAXIMA_TEMPDIR=" + g_work_dir + "/tmp",
        "ECLDIR=" + g_ecl_data_dir + "/",
        // 引擎数据使用标准 autoconf 布局（share/maxima/<ver>/share），
        // 必须让 Maxima 按 autoconf 规则计算 file_search 路径。
        "MAXIMA_LAYOUT_AUTOTOOLS=true",
    };
}

// 启动常驻的 maxima REPL（stdin 是管道，不再是 --batch 后自然退出）。
// 返回空串表示成功，否则是错误信息。
std::string spawn_child() {
    int in_pipe[2], out_pipe[2], err_pipe[2];
    if (pipe(in_pipe) != 0) return "[engine] 创建管道失败";
    if (pipe(out_pipe) != 0) {
        close(in_pipe[0]);
        close(in_pipe[1]);
        return "[engine] 创建管道失败";
    }
    if (pipe(err_pipe) != 0) {
        close(in_pipe[0]);
        close(in_pipe[1]);
        close(out_pipe[0]);
        close(out_pipe[1]);
        return "[engine] 创建管道失败";
    }

    std::vector<std::string> overrides = build_env_overrides();
    const char *override_prefixes[] = {
        "PATH=", "LD_LIBRARY_PATH=", "MAXIMA_PREFIX=",
        "MAXIMA_USERDIR=", "MAXIMA_TEMPDIR=", "ECLDIR=",
        "MAXIMA_LAYOUT_AUTOTOOLS=",
    };
    const size_t prefix_count = sizeof(override_prefixes) / sizeof(override_prefixes[0]);

    // Android app 进程的环境里可能已存在 LD_LIBRARY_PATH/PATH（Zygote 继承）。
    // execve 环境数组出现同名键时，读取方行为取决于实现，可能取第一个旧值。
    // 因此这里必须“替换”而不是“追加”，保证子进程一定拿到引擎自己的路径。
    std::vector<char *> envp;
    for (size_t i = 0; environ[i] != nullptr; i++) {
        bool replaced = false;
        for (size_t p = 0; p < prefix_count; p++) {
            if (strncmp(environ[i], override_prefixes[p], strlen(override_prefixes[p])) == 0) {
                replaced = true;
                break;
            }
        }
        if (!replaced) envp.push_back(environ[i]);
    }
    for (auto &e : overrides) envp.push_back(const_cast<char *>(e.c_str()));
    envp.push_back(nullptr);

    // --very-quiet 抑制横幅与 (%i) 提示符，避免污染 stdout 上的哨兵判定。
    std::string init_arg = "--init-lisp=" + g_init_lisp;
    std::string quiet_arg = "--very-quiet";
    char *const argv[] = {const_cast<char *>(g_path.c_str()),
                          const_cast<char *>(init_arg.c_str()),
                          const_cast<char *>(quiet_arg.c_str()),
                          nullptr};

    const pid_t expected_parent = getpid();
    pid_t pid = fork();
    if (pid == 0) {
        if (prctl(PR_SET_PDEATHSIG, SIGKILL) != 0 || getppid() != expected_parent) {
            _exit(126);
        }
        dup2(in_pipe[0], STDIN_FILENO);
        dup2(out_pipe[1], STDOUT_FILENO);
        dup2(err_pipe[1], STDERR_FILENO);
        close(in_pipe[0]);
        close(in_pipe[1]);
        close(out_pipe[0]);
        close(out_pipe[1]);
        close(err_pipe[0]);
        close(err_pipe[1]);
        chdir(g_work_dir.c_str());
        execve(g_path.c_str(), argv, envp.data());
        _exit(127);
    }

    close(in_pipe[0]);
    close(out_pipe[1]);
    close(err_pipe[1]);

    if (pid < 0) {
        close(in_pipe[1]);
        close(out_pipe[0]);
        close(err_pipe[0]);
        return "[engine] fork 失败";
    }

    g_child = pid;
    g_stdin = in_pipe[1];
    g_stdout = out_pipe[0];
    g_stderr = err_pipe[0];
    __android_log_print(ANDROID_LOG_INFO, LOG_TAG, "maxima started: pid=%d", pid);
    return "";
}

/**
 * 回收子进程并给出退出原因。崩溃诊断（退出码 / 信号）是排查 execve 失败与
 * 段错误的主要线索，进程常驻后仍要在异常退出时保留。
 */
std::string reap_status_note() {
    if (g_child <= 0) return "\n[engine] 引擎进程已退出";
    int status = 0;
    char note[160];
    pid_t r = waitpid(g_child, &status, 0);
    g_child = -1;
    if (r <= 0) {
        snprintf(note, sizeof(note), "\n[engine] 引擎进程已退出");
    } else if (WIFEXITED(status)) {
        snprintf(note, sizeof(note), "\n[exit] 退出码=%d", WEXITSTATUS(status));
        if (WEXITSTATUS(status) == 127) {
            __android_log_print(ANDROID_LOG_ERROR, LOG_TAG,
                                "child exited 127 (likely execve failure): %s", g_path.c_str());
        }
    } else if (WIFSIGNALED(status)) {
        snprintf(note, sizeof(note), "\n[exit] 信号=%d", WTERMSIG(status));
    } else {
        snprintf(note, sizeof(note), "\n[exit] 状态=0x%x", status);
    }
    __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "maxima child exited:%s", note);
    return note;
}

/** 子进程已死则重启。返回空串表示可用。 */
std::string ensure_child() {
    if (g_child > 0) {
        // 非阻塞回收：子进程可能已自行退出（崩溃/被系统杀），此时必须重启，
        // 否则后面的 write 会打在已关闭的管道上。
        int status;
        pid_t r = waitpid(g_child, &status, WNOHANG);
        if (r == g_child) {
            __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "maxima exited unexpectedly");
            g_child = -1;
            close_fd(g_stdin);
            close_fd(g_stdout);
            close_fd(g_stderr);
        } else {
            return "";
        }
    }
    return spawn_child();
}

bool write_all(int fd, const std::string &data) {
    size_t written = 0;
    while (written < data.size()) {
        ssize_t n = write(fd, data.data() + written, data.size() - written);
        if (n > 0) {
            written += static_cast<size_t>(n);
            continue;
        }
        if (n < 0 && errno == EINTR) continue;
        return false;
    }
    return true;
}

/** 把管道里此刻可读的数据丢掉，保证下一次请求从干净的 stdout 开始。 */
void drain(int fd) {
    if (fd < 0) return;
    char buf[4096];
    while (true) {
        pollfd p = {fd, POLLIN, 0};
        if (poll(&p, 1, 0) <= 0) return;
        if (!(p.revents & (POLLIN | POLLHUP))) return;
        ssize_t n = read(fd, buf, sizeof(buf));
        if (n <= 0) return;
    }
}

/**
 * 在常驻进程里跑一个脚本：写 stdin，读 stdout 直到哨兵。
 *
 * 复用不变量：只有哨兵完整到达才保留子进程。超时、取消、EOF、进程意外
 * 退出一律 kill 并在下次请求重启——Maxima 可能停在 asksign 这类交互提问上
 * 等输入，若此时复用，下一份脚本会被当成那道提问的答案，状态就彻底乱了。
 */
std::string run_script(const std::string &script_path, long timeout_ms) {
    g_cancelled = 0;
    std::string start_error = ensure_child();
    if (!start_error.empty()) return start_error;

    drain(g_stdout);
    drain(g_stderr);

    // 常驻进程必须在每个请求前清干净：否则 raw 模式里一句 x: 5 会一直影响
    // 后续计算。省下的是 ECL 映像载入与 Maxima 启动（每次请求 1~3 秒），
    // 脚本里的 load("eigen") 仍会照常重跑——kill(all) 也会清掉它。
    std::string command = "kill(all)$\nbatch(\"" + script_path + "\")$\nmaxmath_done()$\n";
    if (!write_all(g_stdin, command)) {
        kill_child();
        return "[engine] 无法写入引擎进程";
    }

    std::string output;
    std::string err_output;
    const long long deadline = now_ms() + timeout_ms;

    while (true) {
        if (g_cancelled) {
            kill_child();
            return "[engine] 计算已取消";
        }
        long long remaining = deadline - now_ms();
        if (remaining <= 0) {
            kill_child();
            char msg[128];
            snprintf(msg, sizeof(msg), "[engine] 计算超时（%ld 秒）", timeout_ms / 1000);
            return msg;
        }

        pollfd fds[2] = {
            {g_stdout, POLLIN, 0},
            {g_stderr, POLLIN, 0},
        };
        int poll_wait = static_cast<int>(remaining < 500 ? remaining : 500);
        int rc = poll(fds, 2, poll_wait);
        if (rc < 0) {
            if (errno == EINTR) continue;
            kill_child();
            return "[engine] 引擎管道错误";
        }

        // 取消时 kill_child 会在另一个线程关闭管道；bionic 上 poll 可能反复
        // 返回 POLLNVAL 而不是错误，不显式处理就会空转到 deadline。
        if (fds[0].revents & (POLLNVAL | POLLERR)) {
            kill_child();
            return g_cancelled ? "[engine] 计算已取消" : "[engine] 引擎管道已失效";
        }

        if (fds[0].revents & (POLLIN | POLLHUP)) {
            char buf[4096];
            ssize_t n = read(g_stdout, buf, sizeof(buf));
            if (n > 0) {
                output.append(buf, static_cast<size_t>(n));
                size_t at = output.find(SENTINEL);
                if (at != std::string::npos) {
                    // 哨兵之后的残留（换行等）要清掉，否则会串进下一次请求。
                    drain(g_stdout);
                    output.resize(at);
                    if (!err_output.empty()) output += "\n[stderr]\n" + err_output;
                    return output;
                }
            } else {
                // stdout EOF：子进程没了，本次结果不可信。先取回退出状态再
                // 收尾，否则 kill_child 的 SIGKILL 会盖掉真实的崩溃信号。
                std::string note = reap_status_note();
                kill_child();
                output += note;
                if (!err_output.empty()) output += "\n[stderr]\n" + err_output;
                return output;
            }
        }

        // stderr 只做尽力而为的收集：常驻进程不会关闭它，绝不能等它 EOF。
        if (fds[1].revents & (POLLIN | POLLHUP)) {
            char buf[4096];
            ssize_t n = read(g_stderr, buf, sizeof(buf));
            if (n > 0) {
                err_output.append(buf, static_cast<size_t>(n));
            } else {
                // g_stderr 置 -1 后，下一轮 poll 会直接忽略这一项。
                close_fd(g_stderr);
            }
        }
    }
}

}  // namespace

extern "C" JNIEXPORT void JNICALL
Java_com_paruh_maxmath_engine_MaximaEngine_nativeStart(
    JNIEnv *env, jobject, jstring jpath, jstring jruntimeDir, jstring jworkdir,
    jstring juserDir, jstring jinit, jstring jlibdir, jstring jeclDataDir) {
    g_path = jstring_to_string(env, jpath);
    g_runtime_dir = jstring_to_string(env, jruntimeDir);
    g_work_dir = jstring_to_string(env, jworkdir);
    g_user_dir = jstring_to_string(env, juserDir);
    g_init_lisp = jstring_to_string(env, jinit);
    g_lib_dir = jstring_to_string(env, jlibdir);
    g_ecl_data_dir = jstring_to_string(env, jeclDataDir);
    g_configured = true;
    // 写已关闭的管道会收到 SIGPIPE，默认动作是终止整个 :engine 进程。
    signal(SIGPIPE, SIG_IGN);
    __android_log_print(ANDROID_LOG_INFO, LOG_TAG,
                        "configured: path=%s runtime=%s workdir=%s libdir=%s ecldir=%s",
                        g_path.c_str(), g_runtime_dir.c_str(), g_work_dir.c_str(), g_lib_dir.c_str(),
                        g_ecl_data_dir.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_paruh_maxmath_engine_MaximaEngine_nativeRun(
    JNIEnv *env, jobject, jstring jscript, jlong timeout_ms) {
    if (!g_configured) {
        return env->NewStringUTF("[engine] 引擎尚未初始化");
    }
    std::string script = jstring_to_string(env, jscript);
    std::string result = run_script(script, timeout_ms);
    return env->NewStringUTF(result.c_str());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_paruh_maxmath_engine_MaximaEngine_nativeStop(JNIEnv *, jobject) {
    g_cancelled = 1;
    kill_child();
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_paruh_maxmath_engine_MaximaEngine_nativeCancel(JNIEnv *, jobject) {
    g_cancelled = 1;
    kill_child();
    return JNI_TRUE;
}
