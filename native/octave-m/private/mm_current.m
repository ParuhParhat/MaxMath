function a = mm_current(s)
  % 当前 subplot 对应的 axes 结构；没有则返回空。
  if s.current >= 1 && numel(s.axes) >= s.current
    a = s.axes{s.current};
  else
    a = [];
  end
end
