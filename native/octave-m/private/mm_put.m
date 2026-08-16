function s = mm_put(s, a)
  % 把修改后的 axes 写回当前槽位并标记图面脏（maxmath_flush 据此导出）。
  s.axes{s.current} = a;
  s.dirty = true;
end
