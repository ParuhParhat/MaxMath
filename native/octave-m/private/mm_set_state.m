function mm_set_state(s)
  % 写回绘图桥全局状态；所有覆写函数通过 get/set 成对访问。
  global __maxmath_gfx__
  __maxmath_gfx__ = s;
end
