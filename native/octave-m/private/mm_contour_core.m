function a = mm_contour_core(a, args, filled)
  z = [];
  levels = [];
  x = [];
  y = [];
  if numel(args) >= 3 && isnumeric(args{1}) ...
      && isnumeric(args{2}) && isnumeric(args{3})
    x = args{1};
    y = args{2};
    z = args{3};
    if numel(args) >= 4 && isnumeric(args{4})
      levels = args{4};
    end
    if isvector(x) && isvector(y)
      [x, y] = meshgrid(x, y);
    end
  elseif numel(args) >= 1 && isnumeric(args{1})
    z = args{1};
    if numel(args) >= 2 && isnumeric(args{2})
      levels = args{2};
    end
  end
  if isempty(z)
    return
  end
  if isempty(x) && isempty(y)
    [m, n] = size(z);
    [x, y] = meshgrid(1:n, 1:m);
  end
  a.contours{end + 1} = struct('x', x, 'y', y, 'z', z, ...
    'levels', levels, 'filled', filled);
end
