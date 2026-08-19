function h = plot(varargin)
  args = mm_strip_axes(varargin);
  s = mm_state();
  a = mm_current(s);
  if isempty(a)
    return
  end
  if ~a.hold
    a = mm_new_axes();
  end
  % A line added with hold on overlays an imagesc heatmap; it must not
  % replace the image renderer with a plain 2-D axes.
  if ~strcmp(a.type, 'image')
    a.type = '2d';
  end

  i = 1;
  n = numel(args);
  while i <= n
    if ~isnumeric(args{i})
      i = mm_skip_plot_option(args, i);
      continue
    end

    first = args{i};
    if i + 1 <= n && isnumeric(args{i + 1})
      x = first;
      y = args{i + 1};
      i = i + 2;
    else
      y = first;
      x = (1:rows(y))';
      if isvector(y)
        x = (1:numel(y))';
      end
      i = i + 1;
    end

    style = '';
    if i <= n && mm_is_linespec(args{i})
      style = args{i};
      i = i + 1;
    end

    % MATLAB 属性/值对属于刚解析出的序列。桥接层当前不渲染这些
    % 属性，但必须成对跳过，不能把数值属性值或下一组数据吞掉。
    while i <= n && mm_is_plot_property(args{i})
      i = i + 1;
      if i <= n
        i = i + 1;
      end
    end

    a = mm_add_lines(a, x, y, style);
  end

  mm_set_state(mm_put(s, a));
  if nargout > 0
    h = 1;
  end
end

function next = mm_skip_plot_option(args, i)
  next = i + 1;
  if mm_is_plot_property(args{i}) && next <= numel(args)
    next = next + 1;
  end
end

function tf = mm_is_plot_property(value)
  tf = false;
  if ~ischar(value)
    return
  end
  properties = {
    'color', 'displayname', 'linestyle', 'linewidth', ...
    'marker', 'markeredgecolor', 'markerfacecolor', 'markersize', ...
    'visible', 'clipping', 'hittest', 'pickableparts', ...
    'tag', 'userdata'
  };
  tf = any(strcmpi(value, properties));
end

function tf = mm_is_linespec(value)
  tf = false;
  if ~ischar(value) || isempty(value) || mm_is_plot_property(value)
    return
  end
  % 颜色、线型与 marker 的紧凑组合，例如 r--、bo、k:、^。
  tf = ~isempty(regexp(value, '^[ymcrgbwk\.ox+*sdv\^<>ph:\-]+$', 'once'));
end

function a = mm_add_lines(a, x, y, style)
  if isvector(y)
    y = y(:);
    if isvector(x)
      x = x(:);
    end
    if numel(x) ~= numel(y)
      x = (1:numel(y))';
    end
    a.lines{end + 1} = struct('x', x, 'y', y, 'style', style);
  elseif ismatrix(y)
    cols = columns(y);
    if isvector(x) && numel(x) == rows(y)
      xv = x(:);
    else
      xv = (1:rows(y))';
    end
    for c = 1:cols
      a.lines{end + 1} = struct('x', xv, 'y', y(:, c), 'style', style);
    end
  end
end
