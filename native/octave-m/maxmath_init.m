function maxmath_init(mm_dir, work_dir)
% MaxMath 桥接初始化：加入桥接目录、切换工作目录并重置绘图状态机。
  persistent done
  if isequal(done, true)
    return
  end
  done = true;

  warning('off', 'Octave:shadowed-function');
  warning('off', 'Octave:possible-matlab-short-circuit-operator');
  warning('off', 'Octave:function-name-clash');
  warning('off', 'Octave:num-to-str');

  addpath(mm_dir);
  addpath(fullfile(mm_dir, 'private'));

  if nargin >= 2
    mm_load_bundled_signal(work_dir);
  end

  if nargin >= 2 && ~isempty(work_dir)
    try
      cd(work_dir)
    catch
    end
  end

  s = struct('layout', [1 1], 'axes', {{mm_new_axes()}}, ...
    'current', 1, 'dirty', false, ...
    'colormap', 'viridis', 'colorbar', false);
  mm_set_state(s);
end

function mm_load_bundled_signal(work_dir)
  octave_home = getenv('OCTAVE_HOME');
  package_root = fullfile(octave_home, 'share', 'octave', 'packages');
  arch_root = fullfile(octave_home, 'lib', 'octave', 'packages');
  signal_root = fullfile(package_root, 'signal-1.4.8');
  control_root = fullfile(package_root, 'control-4.2.3');
  if isempty(octave_home) || ~exist(signal_root, 'dir') || ~exist(control_root, 'dir')
    return
  end

  registry_dir = fullfile(work_dir, '.pkg');
  if ~exist(registry_dir, 'dir')
    [ok, message] = mkdir(registry_dir);
    if ~ok
      error('MaxMath:signalRegistry', '无法创建 Signal 包注册目录：%s', message);
    end
  end
  registry = fullfile(registry_dir, 'octave_packages');
  pkg('prefix', package_root, arch_root);
  pkg('local_list', registry);
  pkg('rebuild', '-local');
  pkg('load', 'signal');
  if exist('hilbert', 'file') == 0 || exist('butter', 'file') == 0
    error('MaxMath:signalUnavailable', 'Signal 1.4.8 加载后缺少核心函数');
  end
end
