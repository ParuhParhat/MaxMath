function maxmath_execute_file(path, request_id)
  % 安全文件入口：在 base workspace 执行请求文件，并把完整错误栈编码为
  % 单行 MAXMATH_ERROR。函数返回后调用者仍可 flush 并打印哨兵。
  if nargin < 2
    request_id = '';
  end
  try
    if ~ischar(path) || isempty(path)
      error('MaxMath:invalidRequestFile', '请求文件路径不能为空');
    end
    source(path, 'base');
  catch err
    maxmath_emit_error(err, request_id);
  end
end
