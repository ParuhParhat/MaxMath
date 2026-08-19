function maxmath_preview(name, request_id)
  if nargin < 2
    request_id = '';
  end
  v = evalin('base', name);
  [oversized, estimated_bytes] = mm_preview_oversized(v);

  envelope = struct();
  envelope.version = 1;
  envelope.requestId = request_id;
  envelope.class = class(v);
  envelope.shape = size(v);
  envelope.complex = ~isreal(v);
  if oversized
    envelope.kind = 'summary';
    envelope.value = sprintf('<%s %s, %d elements, preview omitted>', ...
      mm_shape_text(size(v)), class(v), numel(v));
    envelope.truncated = true;
    envelope.estimatedBytes = estimated_bytes;
  else
    envelope.kind = mm_preview_kind(v);
    envelope.value = mm_preview_value(v);
    envelope.truncated = ~(ischar(v) || isnumeric(v) || islogical(v));
  end
  printf('MAXMATH_PREVIEW %s\n', mm_json(envelope));
end

function [oversized, estimated_bytes] = mm_preview_oversized(v)
  if ischar(v)
    % UTF-8 can use up to four bytes per code point, plus JSON escaping.
    estimated_bytes = 6 * numel(v) + 1024;
  elseif isnumeric(v) || islogical(v)
    % 24 bytes covers a finite real token and separator. Complex values use
    % two components plus object syntax. The estimate is conservative.
    bytes_per_element = 24;
    if ~isreal(v)
      bytes_per_element = 64;
    end
    estimated_bytes = bytes_per_element * numel(v) + 1024;
  else
    estimated_bytes = 1024;
  end
  oversized = numel(v) > 10000 || estimated_bytes > 196608;
end

function text = mm_shape_text(shape)
  text = strjoin(arrayfun(@num2str, shape, 'UniformOutput', false), 'x');
end

function kind = mm_preview_kind(v)
  if ischar(v)
    kind = 'string';
  elseif isscalar(v)
    kind = 'scalar';
  elseif isvector(v)
    kind = 'vector';
  elseif ismatrix(v)
    kind = 'matrix';
  else
    kind = 'array';
  end
end

function value = mm_preview_value(v)
  if ischar(v)
    value = v;
    return
  end
  if ~(isnumeric(v) || islogical(v))
    value = '<unsupported>';
    return
  end
  if isreal(v) && all(isfinite(v(:)))
    value = v;
    return
  end

  if isscalar(v)
    if isreal(v)
      value = mm_preview_real(v);
    else
      value = struct();
      value.re = mm_preview_real(real(v));
      value.im = mm_preview_real(imag(v));
    end
    return
  end

  value = cell(size(v));
  for k = 1:numel(v)
    if isreal(v)
      value{k} = mm_preview_real(v(k));
    else
      item = struct();
      item.re = mm_preview_real(real(v(k)));
      item.im = mm_preview_real(imag(v(k)));
      value{k} = item;
    end
  end
end

function value = mm_preview_real(v)
  if isnan(v)
    value = 'NaN';
  elseif isinf(v) && v > 0
    value = 'Inf';
  elseif isinf(v)
    value = '-Inf';
  else
    value = v;
  end
end
