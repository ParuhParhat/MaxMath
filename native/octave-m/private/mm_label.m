function mm_label(field, varargin)
  s = mm_state();
  a = mm_current(s);
  if isempty(a)
    return
  end
  if nargin >= 2 && ischar(varargin{1})
    a.(field) = varargin{1};
    mm_set_state(mm_put(s, a));
  end
end
