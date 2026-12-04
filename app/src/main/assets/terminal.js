const terminal = new Terminal({
  fontSize: 13,
  scrollback: 2000,
  theme: { background: '#15131c', foreground: '#fff3df', cursor: '#f0c77b' }
});
const fit = new FitAddon.FitAddon();
terminal.loadAddon(fit);
const roster = document.getElementById('roster');
const version = Ssh.versionName();
if (version) document.getElementById('app-version').textContent = `v${version}`;
const session = document.getElementById('session');
const notice = document.getElementById('notice');
const disconnect = document.getElementById('disconnect');
const stopAgent = document.getElementById('stop-agent');
const surface = document.getElementById('terminal');
const avatar = document.getElementById('session-avatar');
const nameLabel = document.getElementById('session-name');
const stateLabel = document.getElementById('session-state');
const sshCards = new Map();
const selectOutput = document.getElementById('select-output');
const copyOutput = document.getElementById('copy-output');
const liveOutput = document.getElementById('live-output');
const review = document.getElementById('terminal-review');
const reviewStatus = document.getElementById('review-status');
const reviewOutput = document.getElementById('review-output');
function registerSshCard(card) {
  const id = card.dataset.agent;
  const label = document.createElement('small');
  label.className = 'agent-status';
  card.querySelector('.agent-label').append(label);
  card.addEventListener('click', () => {
    if (card.dataset.quickOpen) { delete card.dataset.quickOpen; return; }
    const badge = card.querySelector('.agent-error-badge');
    if (badge) { agentErrors.delete(id); badge.remove(); }
    playTap();
    Ssh.select(id);
  });
  let pressTimer;
  card.addEventListener('pointerdown', () => {
    clearTimeout(pressTimer);
    pressTimer = setTimeout(() => {
      card.dataset.quickOpen = '1';
      toggleQuickActions(id, card);
    }, 550);
  });
  for (const type of ['pointerup', 'pointercancel', 'pointerleave']) {
    card.addEventListener(type, () => clearTimeout(pressTimer));
  }
  card.addEventListener('contextmenu', event => event.preventDefault());
  sshCards.set(id, card);
}
let pendingQuickAction = null;
function toggleQuickActions(id, card) {
  const tile = card.parentElement;
  let popover = tile.querySelector('.quick-actions-popover');
  if (popover && !popover.hidden) {
    popover.hidden = true;
    return;
  }
  if (!popover) {
    const template = document.getElementById('quick-actions-template');
    popover = template.content.firstElementChild.cloneNode(true);
    popover.addEventListener('pointerdown', event => event.stopPropagation());
    popover.append(Object.assign(document.createElement('button'), {
      className: 'utility quick-actions-close', type: 'button', textContent: 'Close',
    }));
    popover.querySelector('.quick-actions-close').addEventListener('click', () => { popover.hidden = true; });
    tile.append(popover);
  }
  const actions = window.getQuickActions ? window.getQuickActions(id) : [];
  const list = popover.querySelector('.quick-actions-items');
  list.replaceChildren();
  for (const action of actions) {
    const item = document.createElement('li');
    const run = document.createElement('button');
    run.type = 'button';
    run.className = 'quick-action-run';
    run.textContent = action;
    run.addEventListener('click', () => {
      playTap();
      for (const other of list.querySelectorAll('.quick-action-run')) other.classList.remove('selected');
      run.classList.add('selected');
      popover.hidden = true;
      if (!session.hidden && sessionAgent === id) {
        Ssh.input(action + '\n');
        setTimeout(() => run.classList.remove('selected'), 600);
      } else {
        pendingQuickAction = action;
        stateLabel.textContent = `Quick action: ${action}`;
        Ssh.select(id);
      }
    });
    item.append(run);
    list.append(item);
  }
  popover.querySelector('.quick-actions-empty').hidden = actions.length > 0;
  popover.hidden = false;
}

const activityLabels = {
  running: 'Running', working: 'Working', idle: 'Idle', approval: 'Needs approval',
  question: 'Question pending', offline: 'Offline · Tap to start', unknown: 'Status unknown',
  setup: 'Choose workspace and model',
};
let agentStatuses = {};
let sessionAgent;
function updateCardStatus(card, status = 'unknown') {
  if (card.dataset.status === status) return false;
  card.dataset.status = status;
  card.querySelector('.agent-status').textContent = activityLabels[status];
  return true;
}

for (const card of roster.querySelectorAll('button[data-agent]')) registerSshCard(card);
window.removeAgentFromRoster = id => {
  const card = sshCards.get(id);
  if (!card) return;
  sshCards.delete(id);
  agentErrors.delete(id);
  forgetOrchestratedProfile(id);
  forgetAgentWardrobe(id);
  card.parentElement.remove();
  scheduleIdle();
  roster.dispatchEvent(new Event('agentrosterchange'));
};
window.restoreHiddenAgents = () => location.reload();
try {
  for (const id of JSON.parse(Ssh.hiddenAgentsList())) {
    const card = sshCards.get(id);
    if (card) { sshCards.delete(id); card.parentElement.remove(); }
  }
} catch { /* first run has no hidden agents */ }
const restoreAgents = document.getElementById('restore-agents');
restoreAgents.hidden = !Ssh.hiddenAgentsList().includes('"');
restoreAgents.addEventListener('click', () => Ssh.restoreHiddenAgents());
const deleteIconSvg = '<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M4 7h16M9 7V4h6v3m3 0-1 13H7L6 7m4 4v5m4-5v5"/></svg>';
for (const card of roster.querySelectorAll('button[data-agent]')) {
  const id = card.dataset.agent;
  if (!card.parentElement.querySelector('.delete-agent')) {
    const del = document.createElement('button');
    del.className = 'delete-agent builtin-delete';
    del.type = 'button';
    del.setAttribute('aria-label', `Delete agent: ${id}`);
    del.setAttribute('aria-haspopup', 'dialog');
    del.innerHTML = deleteIconSvg;
    del.addEventListener('click', event => {
      event.stopPropagation();
      playTap();
      Ssh.confirmDeleteAgent(id);
    });
    card.parentElement.append(del);
  }
}

window.syncOrchestratedAgents = ids => {
  const grid = document.getElementById('agent-grid');
  const addTile = grid.querySelector('.add-agent-tile');
  const remoteIds = new Set(ids);
  for (const id of ids) {
    if (sshCards.has(id)) continue;
    const tile = document.createElement('div');
    tile.className = 'agent-tile';
    const card = document.createElement('button');
    card.className = 'agent';
    card.dataset.agent = id;
    card.type = 'button';
    card.innerHTML = '<span class="portrait" aria-hidden="true"></span>' +
      '<span class="agent-label"><strong></strong><span></span></span>';
    card.querySelector('strong').textContent = id[0].toUpperCase() + id.slice(1);
    tile.append(card);
    const del = document.createElement('button');
    del.className = 'delete-agent builtin-delete';
    del.type = 'button';
    del.setAttribute('aria-label', `Delete agent: ${id}`);
    del.setAttribute('aria-haspopup', 'dialog');
    del.innerHTML = deleteIconSvg;
    del.addEventListener('click', event => {
      event.stopPropagation();
      playTap();
      Ssh.confirmDeleteAgent(id);
    });
    tile.append(del);
    grid.insertBefore(tile, addTile);
    registerSshCard(card);
    registerOrchestratedProfile(card);
    registerAgentWardrobe(card);
  }
  for (const id of [...sshCards.keys()]) {
    if (!remoteIds.has(id) && !sshCards.get(id).classList.contains('managed-agent')) window.removeAgentFromRoster(id);
  }
  roster.dispatchEvent(new Event('agentrosterchange'));
};
const agentErrors = new Map();
const errorDialog = document.createElement('dialog');
errorDialog.id = 'agent-error-dialog';
errorDialog.innerHTML = '<h2 id="agent-error-title"></h2><p id="agent-error-message" class="notice" data-error="true"></p><div class="board-actions"><button class="utility" type="button" autofocus>Close</button></div>';
document.body.append(errorDialog);
errorDialog.querySelector('button').addEventListener('click', () => errorDialog.close());
window.showAgentError = (id, message) => {
  const card = sshCards.get(id);
  if (!card) return;
  agentErrors.set(id, message);
  if (!card.querySelector('.agent-error-badge')) {
    const badge = document.createElement('button');
    badge.className = 'agent-error-badge';
    badge.type = 'button';
    badge.setAttribute('aria-label', 'Show connection error');
    badge.innerHTML = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M10.3 3.9 1.8 18a2 2 0 0 0 1.7 3h17a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0Z"/><path d="M12 9v4M12 17h.01"/></svg>';
    badge.addEventListener('click', event => {
      event.stopPropagation();
      playTap();
      document.getElementById('agent-error-title').textContent = `${agentDisplayName(id)} could not open`;
      document.getElementById('agent-error-message').textContent = agentErrors.get(id) ?? 'Unknown error';
      errorDialog.showModal();
    });
    card.append(badge);
  }
  card.dataset.status = 'error';
  card.querySelector('.agent-status').textContent = 'Error · tap ⚠ for details';
};
window.clearAgentError = id => {
  agentErrors.delete(id);
  sshCards.get(id)?.querySelector('.agent-error-badge')?.remove();
};

window.updateAgentStatuses = statuses => {
  agentStatuses = statuses;
  let changed = false;
  for (const [id, card] of sshCards) {
    if (card.querySelector('.agent-error-badge')) continue;
    if (updateCardStatus(card, statuses[id])) changed = true;
  }
  if (!session.hidden) avatar.dataset.status = statuses[sessionAgent] ?? 'unknown';
  if (changed && !roster.hidden) scheduleIdle();
};

// Idle gestures are decorative; they do not infer agent activity on the Mac.
const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)');
const gestures = [
  ['none', 'translateY(4px) scale(1.04, .94)', 'translateY(-5px) scale(.98, 1.04)', 'none'],
  ['none', 'rotate(-7deg)', 'rotate(6deg)', 'none'],
  ['none', 'translateY(-8px) rotate(-3deg)', 'translateY(1px) scale(1.04, .96)', 'none'],
];
const erickPortrait = roster.querySelector('[data-agent="Erick"] .portrait');
const erickGreeting = [
  'none', 'translateY(2px) scale(1.04, .95)', 'translateY(-12px) rotate(-9deg)',
  'translateY(-9px) rotate(8deg)', 'translateY(-5px) rotate(-5deg)', 'none',
];
let idleTimer;
let idleMotion;
let previousPortrait;

function scheduleIdle() {
  clearTimeout(idleTimer);
  idleMotion?.cancel();
  if (roster.hidden || document.hidden || reducedMotion.matches) return;
  const eligible = card => card?.isConnected && card.dataset.status !== 'offline' && card.dataset.status !== 'working';
  const portraits = [];
  for (const card of sshCards.values()) {
    if (eligible(card)) portraits.push(card.querySelector('.portrait'));
  }
  if (!portraits.length) return;
  idleTimer = setTimeout(() => {
    const choices = portraits.length > 1 ? portraits.filter(portrait => portrait !== previousPortrait) : portraits;
    const portrait = !previousPortrait && portraits.includes(erickPortrait)
      ? erickPortrait : choices[Math.floor(Math.random() * choices.length)];
    if (!eligible(portrait.closest('.agent'))) return scheduleIdle();
    const gesture = portrait === erickPortrait
      ? erickGreeting : gestures[Math.floor(Math.random() * gestures.length)];
    previousPortrait = portrait;
    idleMotion = portrait.animate(gesture.map(transform => ({
      transform,
      transformOrigin: '50% 90%',
    })), { duration: 850, easing: 'ease-in-out' });
    idleMotion.onfinish = scheduleIdle;
  }, previousPortrait ? 1800 + Math.random() * 3800 : 650);
}

document.addEventListener('visibilitychange', scheduleIdle);
reducedMotion.addEventListener('change', scheduleIdle);
scheduleIdle();

const settings = document.getElementById('settings');
const settingsToggle = settings.querySelector('summary');
let tapAudio;
function playTap() {
  try {
    tapAudio ??= new AudioContext();
    if (tapAudio.state === 'suspended') tapAudio.resume();
    const osc = tapAudio.createOscillator();
    const gain = tapAudio.createGain();
    osc.type = 'triangle';
    osc.frequency.setValueAtTime(720, tapAudio.currentTime);
    osc.frequency.exponentialRampToValueAtTime(320, tapAudio.currentTime + 0.09);
    gain.gain.setValueAtTime(0.12, tapAudio.currentTime);
    gain.gain.exponentialRampToValueAtTime(0.0001, tapAudio.currentTime + 0.1);
    osc.connect(gain).connect(tapAudio.destination);
    osc.start();
    osc.stop(tapAudio.currentTime + 0.1);
  } catch {
    // Audio is decorative; a failed context must not block the action.
  }
}
document.addEventListener('click', event => {
  if (!settings.open || event.target.closest('summary') === settingsToggle) return;
  settings.open = false;
  if (settings.contains(event.target)) settingsToggle.focus({ preventScroll: true });
}, { capture: true });
settingsToggle.addEventListener('click', () => playTap());

const teamTab = document.getElementById('tab-team');
const teamPanel = document.getElementById('panel-team');
teamTab.setAttribute('aria-expanded', 'true');
teamTab.addEventListener('click', () => {
  const collapsed = teamTab.getAttribute('aria-expanded') === 'true';
  teamTab.setAttribute('aria-expanded', String(!collapsed));
  teamTab.setAttribute('aria-selected', String(!collapsed));
  teamPanel.hidden = collapsed;
});
document.getElementById('configure').addEventListener('click', () => Ssh.configure());
document.getElementById('check-update').addEventListener('click', () => Ssh.checkForUpdate());
const monitorButton = document.getElementById('agent-notifications');
monitorButton.addEventListener('click', () => Ssh.toggleNotifications());
window.updateMonitorButton = running => {
  monitorButton.setAttribute('aria-pressed', running);
  monitorButton.textContent = running ? 'Disable notifications' : 'Enable notifications';
};
stopAgent.addEventListener('click', () => Ssh.stopAgent());
Ssh.refresh(false);
setInterval(() => {
  if (!document.hidden) Ssh.refresh(false);
}, 8000);
disconnect.addEventListener('click', () => {
  disconnect.disabled = true;
  Ssh.disconnect();
});

let historyRequest = 0;
let reviewingFromSwipe = false;
let selecting = false;

function outputSelection() {
  const selection = getSelection();
  return !selection.isCollapsed && reviewOutput.contains(selection.anchorNode) &&
    reviewOutput.contains(selection.focusNode) ? selection : null;
}

function setSelecting(enabled) {
  selecting = enabled;
  selectOutput.setAttribute('aria-pressed', enabled);
  selectOutput.textContent = enabled ? 'Done selecting' : 'Select text';
  reviewOutput.classList.toggle('selecting', enabled);
  copyOutput.hidden = !enabled;
  copyOutput.disabled = true;
  if (!enabled && reviewOutput.contains(getSelection().anchorNode)) getSelection().removeAllRanges();
  describeReview();
}

let historyState = '';
function describeReview() {
  reviewStatus.textContent = historyState || (selecting
    ? 'Touch and hold a word, then drag the selection handles.'
    : 'Terminal history · Scroll to review older output.');
}

function readScrollback(buffer) {
  const text = [];
  let lineNumber = 0;
  let viewportLine = 0;
  for (let row = 0; row < buffer.length; row++) {
    if (row === buffer.viewportY) viewportLine = lineNumber;
    const line = buffer.getLine(row);
    const wraps = buffer.getLine(row + 1)?.isWrapped;
    text.push(line.translateToString(!wraps), wraps ? '' : '\n');
    if (!wraps) lineNumber++;
  }
  return { text: text.join('').trimEnd(), viewportLine };
}

window.showTerminalHistory = (request, text, error) => {
  if (review.hidden || request !== historyRequest) return;
  historyState = error || (!text ? 'No terminal output yet.' : '');
  reviewOutput.textContent = text;
  reviewOutput.scrollTop = reviewOutput.scrollHeight - reviewOutput.clientHeight - (reviewingFromSwipe ? 54 : 0);
  describeReview();
};

function openTerminalHistory(select, fromSwipe = false) {
  if (selectOutput.disabled) return;
  if (!review.hidden) return setSelecting(select);
  const buffer = terminal.buffer.active;
  historyState = 'Loading terminal history…';
  reviewingFromSwipe = fromSwipe;
  review.hidden = false;
  terminal.blur();
  terminal.options.disableStdin = true;
  surface.inert = true;
  setSelecting(select);
  const request = ++historyRequest;
  // tmux keeps its pane history on the Mac when the local client uses the alternate screen.
  if (buffer.type === 'alternate' || buffer.baseY === 0) Ssh.loadHistory(request);
  else {
    const { text, viewportLine } = readScrollback(buffer);
    showTerminalHistory(request, text, '');
    if (buffer.viewportY < buffer.baseY) {
      reviewOutput.scrollTop = viewportLine * parseFloat(getComputedStyle(reviewOutput).lineHeight);
    }
  }
}

window.closeTerminalHistory = () => {
  if (review.hidden) return false;
  setSelecting(false);
  review.hidden = true;
  reviewOutput.textContent = '';
  surface.inert = false;
  terminal.options.disableStdin = false;
  return true;
};

selectOutput.addEventListener('click', () => openTerminalHistory(!selecting));
liveOutput.addEventListener('click', () => {
  closeTerminalHistory();
  terminal.scrollToBottom();
});
document.addEventListener('selectionchange', () => {
  if (selecting) copyOutput.disabled = !outputSelection();
});
copyOutput.addEventListener('pointerdown', event => event.preventDefault());
copyOutput.addEventListener('click', () => {
  const text = outputSelection()?.toString();
  if (!text) return;
  if (text.length > 100_000) {
    reviewStatus.textContent = 'Select a smaller portion to copy.';
    return;
  }
  Ssh.copyOutput(text);
  reviewStatus.textContent = 'Copied to Android clipboard.';
});

let drag;
surface.addEventListener('pointerdown', event => {
  if (event.pointerType !== 'touch' || !review.hidden) return;
  drag = event.isPrimary ? {
    id: event.pointerId, x: event.clientX, y: event.clientY, scrolling: false,
  } : null;
}, { capture: true });
surface.addEventListener('pointermove', event => {
  if (event.pointerId !== drag?.id || !review.hidden) return;
  const { clientX, clientY } = event;
  const delta = clientY - drag.y;
  if (!drag.scrolling && (Math.abs(delta) < 8 || Math.abs(delta) <= Math.abs(clientX - drag.x))) return;
  drag.scrolling = true;
  const buffer = terminal.buffer.active;
  if (buffer.baseY === 0 || buffer.type === 'alternate') {
    if (delta > 0) openTerminalHistory(false, true);
    drag.y = clientY;
    return;
  }
  const rowHeight = (surface.querySelector('.xterm-screen')?.clientHeight || surface.clientHeight) / terminal.rows;
  if (!rowHeight) return;
  const lines = Math.trunc(delta / rowHeight);
  if (lines) {
    terminal.scrollLines(-lines);
    drag.y += lines * rowHeight;
  }
}, { capture: true });
// Android WebView can keep delivering pointer moves after suppressing the touch stream.
surface.addEventListener('touchmove', event => {
  if (!drag?.scrolling) return;
  event.preventDefault();
  event.stopImmediatePropagation();
}, { capture: true, passive: false });
for (const event of ['pointerup', 'pointercancel']) {
  surface.addEventListener(event, ({ pointerId }) => {
    if (pointerId === drag?.id) drag = null;
  }, { capture: true });
}

terminal.onData(text => {
  if (review.hidden) Ssh.input(text);
});
terminal.onResize(({ cols, rows }) => Ssh.resize(cols, rows));
new ResizeObserver(() => {
  if (!session.hidden) fit.fit();
}).observe(surface);

window.showRoster = (message, error) => {
  if (error) pendingQuickAction = null;
  closeTerminalHistory();
  if (!session.hidden) terminal.blur();
  session.hidden = true;
  avatar.replaceChildren();
  const boardVisible = restoreTaskBoard();
  roster.hidden = boardVisible;
  if (boardVisible && message) showTaskBoardNotice(message, error);
  notice.textContent = message;
  notice.dataset.error = error;
  notice.hidden = !message;
  scheduleIdle();
};

window.showSession = (name, state, message) => {
  const opening = session.hidden;
  if (opening) {
    settings.open = false;
    closeAgentEditor(true);
    suspendTaskBoard();
    sessionAgent = name;
    nameLabel.textContent = agentDisplayName(name);
  }
  roster.hidden = true;
  session.hidden = false;
  if (opening) scheduleIdle();
  if (opening) renderAgentPortrait(avatar, name);
  avatar.dataset.status = agentStatuses[name] ?? 'unknown';
  stateLabel.textContent = message;
  const justConnected = state === 'connected' && stateLabel.dataset.state === 'connecting';
  stateLabel.dataset.state = state;
  selectOutput.disabled = state === 'connecting';
  liveOutput.disabled = state === 'connecting';
  stopAgent.hidden = state === 'connecting';
  if (justConnected) {
    if (pendingQuickAction) {
      const text = pendingQuickAction;
      pendingQuickAction = null;
      setTimeout(() => Ssh.input(text + '\n'), 400);
    }
    Ssh.refresh(false);
  }
  if (opening) {
    disconnect.disabled = false;
    if (!terminal.element) terminal.open(surface);
    terminal.reset();
    terminal.clear();
    fit.fit();
  }
};

window.receive = encoded => terminal.write(Uint8Array.from(atob(encoded), c => c.charCodeAt(0)));
