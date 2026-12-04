function taskBoardDrag(board, columns, moveTask) {
  const cards = new WeakMap();
  const holdMs = 430;
  const slop = 10;
  let gesture;
  let frame = 0;

  function highlight(next) {
    if (gesture.target === next) return;
    gesture.target?.classList.remove('board-drop-target');
    gesture.target = next;
    next?.classList.add('board-drop-target');
  }

  function updateTarget() {
    const lane = document.elementFromPoint(gesture.x, gesture.y)?.closest('.board-column');
    highlight(lane?.parentElement === columns && lane.dataset.status !== gesture.task.status ? lane : null);
  }

  function edgeSpeed(position, start, end) {
    const edge = 48;
    const fromStart = position - start;
    const fromEnd = end - position;
    if (fromStart < edge && fromStart < fromEnd) return -Math.min(edge, edge - fromStart) * .4;
    return Math.min(edge, Math.max(0, edge - fromEnd)) * .4;
  }

  function scrollAtEdge() {
    frame = 0;
    const { x, y } = gesture;
    const view = board.getBoundingClientRect();
    const lanes = columns.getBoundingClientRect();
    const left = columns.scrollLeft;
    const top = board.scrollTop;
    if (y >= lanes.top && y <= Math.min(lanes.bottom, view.bottom)) {
      columns.scrollLeft += edgeSpeed(x, lanes.left, lanes.right);
    }
    board.scrollTop += edgeSpeed(y, view.top, view.bottom);
    if (columns.scrollLeft !== left || board.scrollTop !== top) {
      updateTarget();
      frame = requestAnimationFrame(scrollAtEdge);
    }
  }

  function draw() {
    const { x, y, preview, width, height } = gesture;
    const left = Math.max(8, Math.min(x - width / 2, innerWidth - width - 8));
    const top = y + height + 14 < innerHeight ? y + 14 : y - height - 14;
    preview.style.transform = `translate3d(${left}px, ${top}px, 0)`;
    updateTarget();
    if (!frame) frame = requestAnimationFrame(scrollAtEdge);
  }

  function cancel() {
    if (!gesture) return false;
    clearTimeout(gesture.timer);
    const wasDragging = Boolean(gesture.preview);
    if (wasDragging) {
      cancelAnimationFrame(frame);
      frame = 0;
      gesture.preview.remove();
      gesture.card.classList.remove('board-card-source');
      highlight(null);
      board.classList.remove('board-dragging');
    }
    gesture = null;
    return wasDragging;
  }

  board.addEventListener('touchstart', event => {
    if (event.touches.length !== 1) {
      cancel();
      return;
    }
    if (event.target.closest('button, select, label')) return;
    const card = event.target.closest('.board-card');
    if (!card) return;
    const task = cards.get(card);
    const { identifier, clientX, clientY } = event.changedTouches[0];
    const pending = { card, task, identifier, x: clientX, y: clientY };
    gesture = pending;
    pending.timer = setTimeout(() => {
      if (gesture !== pending || !card.isConnected) return;
      const preview = document.createElement('div');
      preview.className = 'board-drag-preview';
      preview.setAttribute('aria-hidden', 'true');
      preview.textContent = task.title;
      preview.style.setProperty('--card-hue', card.style.getPropertyValue('--card-hue'));
      gesture.preview = preview;
      board.append(preview);
      gesture.width = preview.offsetWidth;
      gesture.height = preview.offsetHeight;
      board.classList.add('board-dragging');
      card.classList.add('board-card-source');
      draw();
    }, holdMs);
  }, { passive: true });

  function changedTouch(event) {
    for (const touch of event.changedTouches) if (touch.identifier === gesture.identifier) return touch;
  }

  board.addEventListener('touchmove', event => {
    if (!gesture) return;
    const touch = changedTouch(event);
    if (!touch) return;
    const { clientX: x, clientY: y } = touch;
    // Before the hold completes, leave ordinary swipes to Android WebView.
    if (!gesture.preview) {
      if ((x - gesture.x) ** 2 + (y - gesture.y) ** 2 > slop ** 2) cancel();
      return;
    }
    if (event.cancelable) event.preventDefault();
    gesture.x = x;
    gesture.y = y;
    draw();
  }, { passive: false });

  board.addEventListener('touchend', event => {
    if (!gesture) return;
    const touch = changedTouch(event);
    if (!touch) return;
    if (!gesture.preview) {
      cancel();
      return;
    }
    event.preventDefault();
    gesture.x = touch.clientX;
    gesture.y = touch.clientY;
    updateTarget();
    const { task, target } = gesture;
    cancel();
    if (target) moveTask(task, target.dataset.status);
  }, { passive: false });
  board.addEventListener('touchcancel', cancel, { passive: true });
  board.addEventListener('contextmenu', event => {
    if (gesture) event.preventDefault();
  });
  document.addEventListener('visibilitychange', () => { if (document.hidden) cancel(); });

  return { register: (card, task) => cards.set(card, task), cancel };
}
