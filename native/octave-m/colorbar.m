function colorbar(varargin)
  s = mm_state();
  if nargin >= 1 && ischar(varargin{1}) && strcmpi(varargin{1}, 'off')
    s.colorbar = false;
  else
    s.colorbar = true;
  end
  s.dirty = true;
  mm_set_state(s);
end
