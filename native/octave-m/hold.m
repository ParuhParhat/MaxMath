function hold(varargin)
  s = mm_state();
  a = mm_current(s);
  if isempty(a)
    return
  end
  if nargin == 0
    a.hold = ~a.hold;
  elseif nargin >= 1
    if ischar(varargin{1})
      if strcmpi(varargin{1}, 'on')
        a.hold = true;
      elseif strcmpi(varargin{1}, 'off')
        a.hold = false;
      end
    end
  end
  mm_set_state(mm_put(s, a));
end
