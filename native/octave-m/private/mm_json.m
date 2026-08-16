function s = mm_json(x)
  if ischar(x)
    s = ['"' mm_json_esc(x) '"'];
  elseif isempty(x)
    s = '[]';
  elseif isnumeric(x) || islogical(x)
    s = mm_json_num(x);
  elseif isstruct(x)
    if numel(x) > 1
      parts = cell(1, numel(x));
      for k = 1:numel(x)
        parts{k} = mm_json(x(k));
      end
      s = ['[' strjoin(parts, ',') ']'];
      return
    end
    f = fieldnames(x);
    parts = cell(1, numel(f));
    for i = 1:numel(f)
      parts{i} = ['"' mm_json_esc(f{i}) '":' mm_json(x.(f{i}))];
    end
    s = ['{' strjoin(parts, ',') '}'];
  elseif iscell(x)
    s = mm_json_cell(x);
  else
    s = 'null';
  end
end

function s = mm_json_cell(x)
  if isempty(x)
    s = '[]';
    return
  end
  d = size(x);
  if numel(d) == 2 && d(1) > 1 && d(2) > 1
    rows = cell(1, d(1));
    for i = 1:d(1)
      values = cell(1, d(2));
      for j = 1:d(2)
        values{j} = mm_json(x{i, j});
      end
      rows{i} = ['[' strjoin(values, ',') ']'];
    end
    s = ['[' strjoin(rows, ',') ']'];
    return
  end
  parts = cell(1, numel(x));
  for i = 1:numel(x)
    parts{i} = mm_json(x{i});
  end
  s = ['[' strjoin(parts, ',') ']'];
end

function s = mm_json_num(x)
  if numel(x) == 1
    s = mm_json_scalar(x);
    return
  end
  d = size(x);
  if numel(d) > 2 || d(1) == 1 || d(2) == 1
    flat = cell(1, numel(x));
    for k = 1:numel(x)
      flat{k} = mm_json_scalar(x(k));
    end
    s = ['[' strjoin(flat, ',') ']'];
    return
  end
  rows = cell(1, d(1));
  for i = 1:d(1)
    r = cell(1, d(2));
    for j = 1:d(2)
      r{j} = mm_json_scalar(x(i, j));
    end
    rows{i} = ['[' strjoin(r, ',') ']'];
  end
  s = ['[' strjoin(rows, ',') ']'];
end

function s = mm_json_scalar(x)
  if islogical(x)
    if x
      s = 'true';
    else
      s = 'false';
    end
  elseif isreal(x)
    s = mm_num(x);
  else
    s = mm_json_complex(x);
  end
end

function s = mm_json_complex(x)
  s = ['{"re":' mm_num(real(x)) ',"im":' mm_num(imag(x)) '}'];
end

function s = mm_num(x)
  if isnan(x) || isinf(x)
    s = 'null';
  else
    s = sprintf('%.15g', x);
  end
end

function s = mm_json_esc(x)
  parts = cell(1, numel(x));
  for i = 1:numel(x)
    code = double(x(i));
    switch code
      case 34
        parts{i} = '\"';
      case 92
        parts{i} = '\\';
      otherwise
        if code < 32
          parts{i} = sprintf('\\u%04x', code);
        else
          parts{i} = x(i);
        end
    end
  end
  s = [parts{:}];
end
