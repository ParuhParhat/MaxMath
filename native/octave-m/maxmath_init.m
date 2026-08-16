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
