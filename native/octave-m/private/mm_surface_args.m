function [x, y, z] = mm_surface_args(args)
  x = [];
  y = [];
  z = [];
  if numel(args) >= 3 && isnumeric(args{1}) ...
      && isnumeric(args{2}) && isnumeric(args{3})
    x = args{1};
    y = args{2};
    z = args{3};
    if isvector(x) && isvector(y)
      [x, y] = meshgrid(x, y);
    end
  elseif numel(args) >= 1 && isnumeric(args{1})
    z = args{1};
    [m, n] = size(z);
    [x, y] = meshgrid(1:n, 1:m);
  end
end
