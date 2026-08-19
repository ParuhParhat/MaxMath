function grid(varargin)
  s = mm_state();
  a = mm_current(s);
  if isempty(a)
    return
  end
  if nargin == 0
    a.grid = ~a.grid;
  elseif ischar(varargin{1})
    if strcmpi(varargin{1}, 'on')
      a.grid = true;
    elseif strcmpi(varargin{1}, 'off')
      a.grid = false;
    end
  end
  mm_set_state(mm_put(s, a));
end
