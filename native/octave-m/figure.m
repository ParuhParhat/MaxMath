function h = figure(varargin)
  s = mm_state();
  s.layout = [1 1];
  s.axes = {mm_new_axes()};
  s.current = 1;
  s.dirty = true;
  mm_set_state(s);
  if nargout > 0
    h = 1;
  end
end
