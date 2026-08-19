function result = view(varargin)
  % Store the requested camera in the MaxMath plot specification. Calling
  % Octave's native view() would enter gca()/axes() handle graphics, which is
  % deliberately unavailable in the headless Android bridge.
  s = mm_state();
  a = mm_current(s);
  if isempty(a)
    if nargout > 0
      result = [60 30];
    end
    return
  end

  camera = a.view;
  args = varargin;
  if numel(args) >= 3 && mm_is_axes_handle(args{1})
    args = args(2:end);
  end

  if isempty(args)
    % Query form: view().
  elseif numel(args) == 1 && isnumeric(args{1})
    value = args{1};
    if isscalar(value)
      if value == 2
        camera = [0 90];
      elseif value == 3
        camera = [-37.5 30];
      end
    elseif numel(value) >= 2
      camera = double(value(1:2));
    end
  elseif numel(args) >= 2 && isnumeric(args{1}) && isnumeric(args{2}) ...
      && isscalar(args{1}) && isscalar(args{2})
    camera = [double(args{1}) double(args{2})];
  end

  if numel(camera) == 2 && all(isfinite(camera))
    a.view = reshape(camera, 1, 2);
    mm_set_state(mm_put(s, a));
  end
  if nargout > 0
    result = a.view;
  end
end

function tf = mm_is_axes_handle(value)
  tf = isnumeric(value) && isscalar(value) && isfinite(value) ...
    && value == floor(value) && value >= 1 && value <= 64;
end
