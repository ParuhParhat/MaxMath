function legend(varargin)
  s = mm_state();
  a = mm_current(s);
  if isempty(a)
    return
  end
  if nargin >= 1 && ischar(varargin{1}) && strcmpi(varargin{1}, 'off')
    a.legend = {};
    mm_set_state(mm_put(s, a));
  elseif nargin >= 1
    items = {};
    if iscell(varargin{1})
      items = varargin{1};
    else
      for i = 1:nargin
        if ischar(varargin{i})
          items{end + 1} = varargin{i};
        end
      end
    end
    a.legend = items;
    mm_set_state(mm_put(s, a));
  end
end
