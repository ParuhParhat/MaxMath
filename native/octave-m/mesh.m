function h = mesh(varargin)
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
  [x, y, z] = mm_surface_args(args);
  if ~isempty(z)
    a.surfaces{end + 1} = struct('x', x, 'y', y, 'z', z, 'kind', 'mesh');
  end
  mm_set_state(mm_put(s, a));
  if nargout > 0
    h = 1;
  end
end
