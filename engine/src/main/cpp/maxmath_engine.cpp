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
#include <fcntl.h>
#include <errno.h>

extern char **environ;

namespace {

constexpr const char *LOG_TAG = "MaximaEngine";

pid_t g_child = -1;
int g_stdout = -1;
int g_stderr = -1;
volatile sig_atomic_t g_cancelled = 0;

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

void kill_child() {
    if (g_child > 0) {
        kill(g_child, SIGKILL);
        waitpid(g_child, nullptr, 0);
        g_child = -1;
    }
    if (g_stdout >= 0) {
        close(g_stdout);
        g_stdout = -1;
    }
    if (g_stderr >= 0) {
        close(g_stderr);
        g_stderr = -1;
    }
}

// 每个请求独立启动一个 maxima -batch 进程，完成后自然退出：
// 完成信号 = 进程退出，而不是依赖 stdout 上的哨兵（Android 上可能因
// 缓冲不刷新而永远等不到）。超时则杀进程并返回超时标记。
std::string run_maxima(const std::string &path, const std::string &work_dir,
                       const std::string &init_lisp, const std::string &script_path,
                       const std::string &lib_dir, const std::string &ecl_data_dir,
                       long timeout_ms) {
    g_cancelled = 0;
    if (g_child > 0) return "[engine] 已有计算在进行中";

    __android_log_print(ANDROID_LOG_INFO, LOG_TAG,
                        "run: path=%s workdir=%s libdir=%s ecldir=%s",
                        path.c_str(), work_dir.c_str(), lib_dir.c_str(), ecl_data_dir.c_str());

    int out_pipe[2], err_pipe[2];
    if (pipe(out_pipe) != 0 || pipe(err_pipe) != 0) {
        return "[engine] 创建管道失败";
    }

    // 构造子进程环境：bin/ 与原生库目录加入 PATH，原生库目录与引擎 lib/
    // 加入 LD_LIBRARY_PATH（maxima 依赖 libecl.so），ECLDIR 指向 ECL
    // 运行文件（sb-bsd-sockets.fas 等；末尾斜杠是 ECL 的要求），并让
    // Maxima 找到打包后的 share 目录。
    std::string path_var = "PATH=" + lib_dir + ":" + work_dir + "/bin:" +
                           (getenv("PATH") ? getenv("PATH") : "");
    std::string ld_var = "LD_LIBRARY_PATH=" + lib_dir + ":" + work_dir + "/lib:" + work_dir + "/bin";
    std::string md_var = "MAXIMA_PREFIX=" + work_dir;
    std::string mu_var = "MAXIMA_USERDIR=" + work_dir + "/user";
    std::string mt_var = "MAXIMA_TEMPDIR=" + work_dir + "/tmp";
    std::string ecl_dir = "ECLDIR=" + ecl_data_dir + "/";
    // 引擎数据使用标准 autoconf 布局（share/maxima/<ver>/share），
    // 必须让 Maxima 按 autoconf 规则计算 file_search 路径。
    std::string layout_var = "MAXIMA_LAYOUT_AUTOTOOLS=true";

    // Android app 进程的环境里可能已存在 LD_LIBRARY_PATH/PATH（Zygote 继承）。
    // execve 环境数组出现同名键时，读取方行为取决于实现，可能取第一个旧值。
    // 因此这里必须“替换”而不是“追加”，保证子进程一定拿到引擎自己的路径。
    std::vector<std::string> overrides = {
        path_var, ld_var, md_var, mu_var, mt_var, ecl_dir, layout_var};
    const char *override_prefixes[] = {
        "PATH=", "LD_LIBRARY_PATH=", "MAXIMA_PREFIX=",
        "MAXIMA_USERDIR=", "MAXIMA_TEMPDIR=", "ECLDIR=",
        "MAXIMA_LAYOUT_AUTOTOOLS=",
    };
    const size_t prefix_count = sizeof(override_prefixes) / sizeof(override_prefixes[0]);

    std::vector<char *> envp;
    for (size_t i = 0; environ[i] != nullptr; i++) {
        bool replaced = false;
        for (size_t p = 0; p < prefix_count; p++) {
            size_t len = strlen(override_prefixes[p]);
            if (strncmp(environ[i], override_prefixes[p], len) == 0) {
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            envp.push_back(environ[i]);
        }
    }
    for (auto &e : overrides) {
        envp.push_back(const_cast<char *>(e.c_str()));
    }
    envp.push_back(nullptr);

    std::string init_arg = "--init-lisp=" + init_lisp;
    std::string batch_arg = "--batch=" + script_path;
    char *const argv[] = {const_cast<char *>(path.c_str()),
                          const_cast<char *>(init_arg.c_str()),
                          const_cast<char *>(batch_arg.c_str()),
                          nullptr};

    pid_t pid = fork();
    if (pid == 0) {
        int devnull = open("/dev/null", O_RDONLY);
        if (devnull >= 0) {
            dup2(devnull, STDIN_FILENO);
            close(devnull);
        }
        dup2(out_pipe[1], STDOUT_FILENO);
        dup2(err_pipe[1], STDERR_FILENO);
        close(out_pipe[0]);
        close(out_pipe[1]);
        close(err_pipe[0]);
        close(err_pipe[1]);
        chdir(work_dir.c_str());
        execve(path.c_str(), argv, envp.data());
        char msg[256];
        snprintf(msg, sizeof(msg),
                 "[engine] execve 失败: errno=%d path=%s", errno, path.c_str());
        write(err_pipe[1], msg, strlen(msg));
        _exit(127);
    }

    close(out_pipe[1]);
    close(err_pipe[1]);

    if (pid < 0) {
        close(out_pipe[0]);
        close(err_pipe[0]);
        return "[engine] fork 失败";
    }

    g_child = pid;
    g_stdout = out_pipe[0];
    g_stderr = err_pipe[0];

    std::string output;
    std::string err_output;
    pollfd fds[2] = {
        {g_stdout, POLLIN, 0},
        {g_stderr, POLLIN, 0},
    };
    const long long deadline = now_ms() + timeout_ms;
    bool out_open = true;
    bool err_open = true;

    while (out_open || err_open) {
        // 取消时 kill_child 会关闭管道：bionic 上 poll 可能反复返回
        // POLLNVAL（而不是 EBADF），必须显式检查取消标志立即退出，
        // 否则会空转到原 deadline，后续计算长期卡住。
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
        int poll_wait = static_cast<int>(remaining < 5000 ? remaining : 5000);
        int rc = poll(fds, 2, poll_wait);
        if (rc < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (out_open && (fds[0].revents & (POLLIN | POLLHUP))) {
            char buf[4096];
            ssize_t n = read(g_stdout, buf, sizeof(buf));
            if (n > 0) {
                output.append(buf, static_cast<size_t>(n));
            } else {
                close(g_stdout);
                g_stdout = -1;
                out_open = false;
            }
        }
        if (err_open && (fds[1].revents & (POLLIN | POLLHUP))) {
            char buf[4096];
            ssize_t n = read(g_stderr, buf, sizeof(buf));
            if (n > 0) {
                err_output.append(buf, static_cast<size_t>(n));
            } else {
                close(g_stderr);
                g_stderr = -1;
                err_open = false;
            }
        }
    }

    // 管道 EOF 后回收子进程；若还没退出（极少数情况）最多等 1 秒再杀。
    int child_status = -1;
    bool child_reaped = false;
    if (g_child > 0) {
        int status;
        for (int i = 0; i < 10; i++) {
            pid_t r = waitpid(g_child, &status, WNOHANG);
            if (r == g_child) {
                child_status = status;
                child_reaped = true;
                g_child = -1;
                break;
            }
            usleep(100000);
        }
        if (g_child > 0) kill_child();
    }

    if (child_reaped) {
        char note[160];
        if (WIFEXITED(child_status)) {
            snprintf(note, sizeof(note), "\n[exit] 退出码=%d", WEXITSTATUS(child_status));
            if (WEXITSTATUS(child_status) == 127) {
                __android_log_print(ANDROID_LOG_ERROR, LOG_TAG,
                                    "child exited 127 (likely execve failure): %s", path.c_str());
            }
        } else if (WIFSIGNALED(child_status)) {
            snprintf(note, sizeof(note), "\n[exit] 信号=%d", WTERMSIG(child_status));
        } else {
            snprintf(note, sizeof(note), "\n[exit] 状态=0x%x", child_status);
        }
        output += note;
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG,
                            "maxima child exited: %s", note + 1);
    }

    if (g_cancelled) {
        return "[engine] 计算已取消";
    }

    if (!err_output.empty()) {
        output += "\n[stderr]\n" + err_output;
    }
    return output;
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_paruh_maxmath_engine_MaximaEngine_nativeRun(
    JNIEnv *env, jobject, jstring jpath, jstring jworkdir, jstring jinit,
    jstring jscript, jstring jlibdir, jstring jeclDataDir, jlong timeout_ms) {
    std::string path = jstring_to_string(env, jpath);
    std::string workdir = jstring_to_string(env, jworkdir);
    std::string init = jstring_to_string(env, jinit);
    std::string script = jstring_to_string(env, jscript);
    std::string libdir = jstring_to_string(env, jlibdir);
    std::string ecldata = jstring_to_string(env, jeclDataDir);
    std::string result = run_maxima(path, workdir, init, script, libdir, ecldata, timeout_ms);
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
