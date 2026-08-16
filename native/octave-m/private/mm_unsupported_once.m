function mm_unsupported_once(name)
  persistent warned
  if isempty(warned)
    warned = containers.Map();
  end
  if ~warned.isKey(name)
    warned(name) = true;
    warning('MaxMath:unsupported', ['MaxMath: ' name '() 暂不支持，已忽略。']);
  end
end
