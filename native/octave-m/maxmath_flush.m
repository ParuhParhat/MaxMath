function maxmath_flush(outfile, request_id)
  if nargin < 2
    request_id = '';
  end
  s = mm_state();
  if ~s.dirty
    return
  end

  axc = cell(1, numel(s.axes));
  for k = 1:numel(s.axes)
    a = s.axes{k};
    o = struct();
    o.position = k;
    o.type = a.type;
    o.title = a.title;
    o.xlabel = a.xlabel;
    o.ylabel = a.ylabel;
    o.zlabel = a.zlabel;
    o.legend = a.legend;
    o.grid = a.grid;
    o.xlim = a.xlim;
    o.ylim = a.ylim;
    o.zlim = a.zlim;
    o.axismode = a.axismode;
    o.visible = a.visible;
    o.lines = a.lines;
    o.lines3d = a.lines3d;
    o.surfaces = a.surfaces;
    o.contours = a.contours;
    o.images = a.images;
    o.texts = a.texts;
    o.clim = a.clim;
    o.ydirection = a.ydirection;
    o.view = a.view;
    o.colormap = s.colormap;
    o.colorbar = s.colorbar;
    axc{k} = o;
  end
  spec = struct();
  spec.version = 1;
  spec.requestId = request_id;
  spec.layout = s.layout;
  spec.axes = axc;

  outdir = fileparts(outfile);
  if isempty(outdir)
    outdir = '.';
  end
  safe_request_id = regexprep(request_id, '[^A-Za-z0-9_.-]', '_');
  if isempty(safe_request_id)
    safe_request_id = 'legacy';
  end
  [~, outname, outext] = fileparts(outfile);
  tmpprefix = [outname outext '.tmp.' safe_request_id '.'];
  tmpfile = tempname(outdir, tmpprefix);
  fid = fopen(tmpfile, 'w');
  if fid < 0
    mm_flush_error('MaxMath:plotWrite', ...
      sprintf('无法创建 plot_spec.json 临时文件：%s', tmpfile), request_id);
    return
  end

  try
    written = fprintf(fid, '%s\n', mm_json(spec));
    if written < 0
      error('MaxMath:plotWrite', '写入 plot_spec.json 临时文件失败');
    end
    closed = fclose(fid);
    fid = -1;
    if closed ~= 0
      error('MaxMath:plotWrite', '关闭 plot_spec.json 临时文件失败');
    end
    [status, message] = rename(tmpfile, outfile);
    if status ~= 0
      if exist(tmpfile, 'file')
        unlink(tmpfile);
      end
      mm_flush_error('MaxMath:plotWrite', ...
        sprintf('无法原子更新 plot_spec.json：%s', message), request_id);
      return
    end
  catch err
    if fid >= 0
      fclose(fid);
    end
    if exist(tmpfile, 'file')
      unlink(tmpfile);
    end
    maxmath_emit_error(err, request_id);
    return
  end

  s.dirty = false;
  mm_set_state(s);
end

function mm_flush_error(identifier, message, request_id)
  try
    error(identifier, '%s', message);
  catch err
    maxmath_emit_error(err, request_id);
  end
end
