function h = contour(varargin)
  args = mm_strip_axes(varargin);
  s = mm_state();
  a = mm_current(s);
  if isempty(a)
    return
  end
  if ~a.hold
    a = mm_new_axes();
  end
  a.type = 'contour';
  a = mm_contour_core(a, args, false);
  mm_set_state(mm_put(s, a));
  if nargout > 0
    h = 1;
  end
end
