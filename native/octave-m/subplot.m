function h = subplot(m, n, p)
  if nargin < 2
    return
  end
  if nargin < 3
    p = 1;
  end
  s = mm_state();
  s.layout = [m n];
  if numel(s.axes) < p
    for k = (numel(s.axes) + 1):p
      s.axes{k} = mm_new_axes();
    end
  end
  s.current = p;
  mm_set_state(s);
  if nargout > 0
    h = p;
  end
end
