function varargout = zlim(varargin)
  mm_limit('zlim', varargin{:});
  if nargout > 0
    s = mm_state();
    a = mm_current(s);
    varargout{1} = a.zlim;
  end
end
