function maxmath_execute(command, request_id)
  % 字符串求值边界，保留给宿主工具与兼容调用。Android 应优先把请求写入
  % work/requests/<safe-id>.m，再调用 maxmath_execute_file，避免命令转义。
  if nargin < 2
    request_id = '';
  end
  try
    evalin('base', command);
  catch err
    maxmath_emit_error(err, request_id);
  end
end
