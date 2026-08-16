function h = text(varargin)
  % Capture common 2-D/3-D text annotations without entering Octave's native
  % handle-graphics implementation. Property/value pairs are accepted and
  % ignored by the current renderer.
  s = mm_state();
  a = mm_current(s);
  if isempty(a)
    if nargout > 0
      h = 1;
    end
    return
  end

  [x, y, z, labels] = mm_text_args(varargin);
  count = min([numel(x), numel(y), numel(labels)]);
  for i = 1:count
    zi = [];
    if ~isempty(z)
      zi = z(min(i, numel(z)));
    end
    a.texts{end + 1} = struct( ...
      'x', x(min(i, numel(x))), ...
      'y', y(min(i, numel(y))), ...
      'z', zi, ...
      'text', labels{i});
  end
  if count > 0
    mm_set_state(mm_put(s, a));
  end
  if nargout > 0
    h = 1;
  end
end

function [x, y, z, labels] = mm_text_args(args)
  x = [];
  y = [];
  z = [];
  labels = {};
  if numel(args) < 3 || ~isnumeric(args{1}) || ~isnumeric(args{2})
    return
  end
  x = args{1}(:);
  y = args{2}(:);
  label_index = 3;
  if numel(args) >= 4 && isnumeric(args{3})
    z = args{3}(:);
    label_index = 4;
  end
  if label_index > numel(args)
    x = [];
    y = [];
    z = [];
    return
  end
  labels = mm_text_labels(args{label_index});
  if isempty(labels)
    x = [];
    y = [];
    z = [];
    return
  end
  count = max([numel(x), numel(y), numel(labels)]);
  if numel(x) == 1 && count > 1
    x = repmat(x, count, 1);
  end
  if numel(y) == 1 && count > 1
    y = repmat(y, count, 1);
  end
  if numel(labels) == 1 && count > 1
    labels = repmat(labels, count, 1);
  end
end

function labels = mm_text_labels(value)
  labels = {};
  if ischar(value)
    if rows(value) <= 1
      labels = {value};
    else
      labels = cellstr(value);
    end
  elseif iscell(value)
    for i = 1:numel(value)
      if ischar(value{i})
        labels{end + 1} = value{i};
      end
    end
  elseif isnumeric(value) || islogical(value)
    for i = 1:numel(value)
      labels{end + 1} = num2str(value(i));
    end
  end
end
