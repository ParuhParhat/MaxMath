function h = imagesc(varargin)
% Record an indexed/scaled 2-D image without entering handle graphics.
  args = mm_strip_axes(varargin);
  s = mm_state();
  a = mm_current(s);
  if isempty(a)
    if nargout > 0, h = []; end
    return
  end

  numeric = args(cellfun(@isnumeric, args));
  if isempty(numeric)
    if nargout > 0, h = 1; end
    return
  elseif numel(numeric) >= 3
    x = numeric{1};
    y = numeric{2};
    c = numeric{3};
  else
    c = numeric{1};
    x = [1 columns(c)];
    y = [1 rows(c)];
    if numel(numeric) >= 2 && isvector(numeric{2}) && numel(numeric{2}) == 2
      a.clim = double(numeric{2}(:).');
    end
  end
  if ~ismatrix(c)
    c = squeeze(c);
  end
  if ~isreal(c)
    c = abs(c);
  end
  if ~a.hold
    a = mm_new_axes();
  end
  a.type = 'image';
  a.ydirection = 'reverse';
  a.images{end + 1} = struct('x', x(:).', 'y', y(:).', 'c', double(c));
  mm_set_state(mm_put(s, a));
  if nargout > 0
    h = 1;
  end
end
