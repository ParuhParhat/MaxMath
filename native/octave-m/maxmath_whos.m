function maxmath_whos(request_id)
  if nargin < 1
    request_id = '';
  end
  % Capturing evalin('base', 'whos') directly creates/overwrites base `ans`
  % with the returned struct. Use an explicitly assigned internal global as
  % transport so a workspace refresh is observational and never mutates user
  % variables.
  global __maxmath_whos_snapshot__
  __maxmath_whos_snapshot__ = [];
  unwind_protect
    evalin('base', ['global __maxmath_whos_snapshot__; ' ...
      '__maxmath_whos_snapshot__ = whos;']);
    w = __maxmath_whos_snapshot__;
  unwind_protect_cleanup
    evalin('base', 'clear __maxmath_whos_snapshot__;');
    __maxmath_whos_snapshot__ = [];
  end_unwind_protect
  out = struct('name', {}, 'class', {}, 'dims', {}, 'bytes', {}, ...
    'complex', {}, 'sparse', {}, 'global', {});
  k = 0;
  for i = 1:numel(w)
    v = w(i);
    if strncmp(v.name, '__maxmath_', 10)
      continue
    end
    k = k + 1;
    out(k).name = v.name;
    out(k).class = v.class;
    out(k).dims = v.size;
    out(k).bytes = v.bytes;
    out(k).complex = logical(v.complex);
    out(k).sparse = logical(v.sparse);
    out(k).global = logical(v.global);
  end
  items = cell(1, numel(out));
  for i = 1:numel(out)
    items{i} = out(i);
  end
  envelope = struct();
  envelope.version = 1;
  envelope.requestId = request_id;
  envelope.variables = items;
  printf('MAXMATH_WHOS %s\n', mm_json(envelope));
end
