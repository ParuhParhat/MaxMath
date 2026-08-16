function colormap(varargin)
  s = mm_state();
  if nargin < 1
    return
  end
  name = '';
  value = varargin{1};
  if ischar(value)
    name = lower(value);
  elseif isnumeric(value) && ismatrix(value) && columns(value) == 3 ...
      && rows(value) >= 1
    name = mm_colormap_name(value);
  end
  if ~isempty(name)
    s.colormap = name;
    s.dirty = true;
    mm_set_state(s);
  end
end

function name = mm_colormap_name(value)
  name = '';
  supported = {'jet', 'hot', 'gray', 'autumn', 'cool', 'hsv'};
  for i = 1:numel(supported)
    try
      candidate = feval(supported{i}, rows(value));
      if isequal(size(candidate), size(value)) ...
          && max(abs(double(candidate(:)) - double(value(:)))) < 1e-10
        name = supported{i};
        return
      end
    catch
      % Ignore colormaps unavailable in the host Octave version.
    end
  end
end
