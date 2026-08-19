function h = stem(varargin)
% MaxMath bridge implementation of the common stem(X,Y,...) forms.
  args = mm_strip_axes(varargin);
  s = mm_state();
  a = mm_current(s);
  if isempty(a)
    if nargout > 0, h = []; end
    return
  end
  if ~a.hold
    a = mm_new_axes();
  end

  numeric = find(cellfun(@isnumeric, args));
  if isempty(numeric)
    if nargout > 0, h = 1; end
    return
  end
  if numel(numeric) >= 2 && numeric(2) == numeric(1) + 1
    x = args{numeric(1)};
    y = args{numeric(2)};
  else
    y = args{numeric(1)};
    x = (1:rows(y))';
    if isvector(y)
      x = (1:numel(y))';
    end
  end

  a.type = '2d';
  if isvector(y)
    a = mm_add_stem(a, x, y);
  elseif ismatrix(y)
    for column = 1:columns(y)
      if isvector(x) && numel(x) == rows(y)
        xv = x;
      else
        xv = (1:rows(y))';
      end
      a = mm_add_stem(a, xv, y(:, column));
    end
  end
  mm_set_state(mm_put(s, a));
  if nargout > 0
    h = 1;
  end
end

function a = mm_add_stem(a, x, y)
  x = x(:);
  y = y(:);
  if numel(x) ~= numel(y)
    x = (1:numel(y))';
  end
  count = numel(y);
  xo = NaN(max(0, count * 3 - 1), 1);
  yo = NaN(max(0, count * 3 - 1), 1);
  for index = 1:count
    offset = (index - 1) * 3 + 1;
    xo(offset:offset + 1) = x(index);
    yo(offset:offset + 1) = [0; y(index)];
  end
  a.lines{end + 1} = struct('x', xo, 'y', yo, 'style', 'o');
end
