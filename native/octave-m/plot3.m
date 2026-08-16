function h = plot3(varargin)
  args = mm_strip_axes(varargin);
  s = mm_state();
  a = mm_current(s);
  if isempty(a)
    return
  end
  if ~a.hold
    a = mm_new_axes();
  end
  a.type = '3d';
  if numel(args) >= 3 && isnumeric(args{1}) && isnumeric(args{2}) ...
      && isnumeric(args{3})
    x = args{1}(:);
    y = args{2}(:);
    z = args{3}(:);
    style = '';
    if numel(args) >= 4 && ischar(args{4})
      style = args{4};
    end
    n = min([numel(x), numel(y), numel(z)]);
    a.lines3d{end + 1} = struct('x', x(1:n), 'y', y(1:n), 'z', z(1:n), ...
      'style', style);
  end
  mm_set_state(mm_put(s, a));
  if nargout > 0
    h = 1;
  end
end
