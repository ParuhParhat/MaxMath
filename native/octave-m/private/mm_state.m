function s = mm_state()
  % 读取绘图桥全局状态（惰性初始化），供各覆写函数共享。
  global __maxmath_gfx__
  if isempty(__maxmath_gfx__)
    __maxmath_gfx__ = struct('layout', [1 1], 'axes', {{mm_new_axes()}}, ...
      'current', 1, 'dirty', false, ...
      'colormap', 'viridis', 'colorbar', false);
  end
  s = __maxmath_gfx__;
end
