function maxmath_emit_error(err, request_id)
  envelope = struct();
  envelope.version = 1;
  envelope.kind = 'error';
  envelope.requestId = request_id;
  envelope.identifier = mm_error_field(err, 'identifier', '');
  envelope.message = mm_error_field(err, 'message', 'Octave error');
  envelope.stack = mm_error_stack(err);
  printf('MAXMATH_ERROR %s\n', mm_json(envelope));
end

function stack = mm_error_stack(err)
  stack = {};
  raw = mm_error_field(err, 'stack', ...
    struct('file', {}, 'name', {}, 'line', {}, 'column', {}));
  for i = 1:numel(raw)
    frame = struct();
    frame.file = mm_error_field(raw(i), 'file', '');
    frame.name = mm_error_field(raw(i), 'name', '');
    frame.line = mm_error_field(raw(i), 'line', 0);
    frame.column = mm_error_field(raw(i), 'column', 0);
    stack{end + 1} = frame;
  end
end

function value = mm_error_field(err, name, fallback)
  if isstruct(err) && isfield(err, name)
    value = err.(name);
  else
    value = fallback;
  end
end
