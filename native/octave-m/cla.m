function cla()
  s = mm_state();
  s.axes{s.current} = mm_new_axes();
  s.dirty = true;
  mm_set_state(s);
end
