function varargout = xlim(varargin)
  mm_limit('xlim', varargin{:});
  if nargout > 0
    s = mm_state();
    a = mm_current(s);
    varargout{1} = a.xlim;
  end
end
