function varargout = caxis(varargin)
% Color-limit bridge for imagesc/surf/contour artifacts.
  s = mm_state();
  a = mm_current(s);
  if isempty(a)
    if nargout > 0, varargout{1} = []; end
    return
  end
  args = mm_strip_axes(varargin);
  if ~isempty(args)
    value = args{1};
    if isnumeric(value) && numel(value) == 2 && all(isfinite(value(:)))
      a.clim = double(value(:).');
      s = mm_put(s, a);
      mm_set_state(s);
    elseif ischar(value) && strcmpi(value, 'auto')
      a.clim = [];
      s = mm_put(s, a);
      mm_set_state(s);
    end
  end
  if nargout > 0
    varargout{1} = a.clim;
  end
end
