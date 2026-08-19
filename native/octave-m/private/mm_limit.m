function mm_limit(field, varargin)
  s = mm_state();
  a = mm_current(s);
  if isempty(a)
    return
  end
  if nargin >= 2 && isnumeric(varargin{1}) && numel(varargin{1}) == 2
    a.(field) = [varargin{1}(1) varargin{1}(2)];
    mm_set_state(mm_put(s, a));
  end
end
