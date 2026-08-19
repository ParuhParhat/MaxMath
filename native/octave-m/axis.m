function varargout = axis(varargin)
  s = mm_state();
  a = mm_current(s);
  if isempty(a)
    return
  end
  if nargin >= 1
    v = varargin{1};
    if isnumeric(v) && numel(v) >= 4
      a.xlim = [v(1) v(2)];
      a.ylim = [v(3) v(4)];
      if numel(v) >= 6
        a.zlim = [v(5) v(6)];
      end
      a.axismode = 'manual';
    elseif ischar(v)
      switch lower(v)
        case 'on'
          a.visible = true;
        case 'off'
          a.visible = false;
        case {'equal', 'square'}
          a.axismode = 'equal';
        case 'tight'
          a.axismode = 'tight';
        case {'auto', 'normal'}
          a.axismode = 'auto';
        case 'xy'
          a.ydirection = 'normal';
        case 'ij'
          a.ydirection = 'reverse';
      end
    end
  end
  mm_set_state(mm_put(s, a));
  if nargout > 0
    if numel(a.xlim) == 2 && numel(a.ylim) == 2
      varargout{1} = [a.xlim(1) a.xlim(2) a.ylim(1) a.ylim(2)];
    else
      varargout{1} = [];
    end
  end
end
