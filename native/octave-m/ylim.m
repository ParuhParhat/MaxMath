function varargout = ylim(varargin)
  mm_limit('ylim', varargin{:});
  if nargout > 0
    s = mm_state();
    a = mm_current(s);
    varargout{1} = a.ylim;
  end
end
