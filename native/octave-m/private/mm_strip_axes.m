function args = mm_strip_axes(args)
  % 只有参数不少于 3 个时才把首个小整数当作 axes 句柄剥离：
  % plot(ax,x,y) 是三个参数；plot(5) 或 plot(0,y) 这类「标量作为数据」
  % 的合法调用不能被误判为句柄。
  if numel(args) < 3
    return
  end
  if numel(args) >= 1 && isnumeric(args{1}) && isscalar(args{1}) ...
      && isfinite(args{1}) && args{1} == floor(args{1}) ...
      && args{1} >= 0 && args{1} <= 64
    args = args(2:end);
  end
end
