(() => {
  const byId = id => document.getElementById(id);
  const board = byId('task-board');
  const boardTitle = byId('task-board-title');
  const opener = byId('open-task-board');
  const projectSelect = byId('board-project');
  const agentFilter = byId('board-agent-filter');
  const newTask = byId('board-new-task');
  const columns = byId('board-columns');
  const empty = byId('board-empty');
  const projectEditor = byId('board-project-editor');
  const taskEditor = byId('board-task-editor');
  const history = byId('board-history');
  const projectForm = byId('board-project-form');
  const taskForm = byId('board-task-form');
  const field = name => taskForm.elements.namedItem(name);
  const dialogs = [projectEditor, taskEditor, history];
  const activeDialog = () => dialogs.find(dialog => dialog.open);
  const agentName = id => id ? agentDisplayName(id) : 'Unassigned';
  const statuses = new Map([
    ['pending', 'Pending'], ['in_progress', 'In progress'], ['review', 'Review'], ['done', 'Done'],
  ]);
  const taskFields = ['title', 'description', 'criteria', 'agent', 'status', 'blockedReason', 'result'];
  const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });
  let boardIntent = false;
  let projectId = '';
  let editingId = '';
  const drag = taskBoardDrag(board, columns, moveTask);

  function element(tag, text, className) {
    const node = document.createElement(tag);
    if (text !== undefined) node.textContent = text;
    if (className) node.className = className;
    return node;
  }

  function addOption(select, value, label) {
    const option = element('option', label);
    option.value = value;
    select.append(option);
  }

  function fillAgents(select, filter, selected = select.selectedOptions[0]?.value) {
    select.replaceChildren();
    if (filter) addOption(select, '*', 'All agents');
    addOption(select, '', 'Unassigned');
    for (const id of sshCards.keys()) addOption(select, id, agentName(id));
    select.value = selected === '' || sshCards.has(selected) ? selected : filter ? '*' : '';
  }

  function fillStatuses(select) {
    for (const [id, label] of statuses) addOption(select, id, label);
  }

  function showNotice(message, error = false) {
    const target = activeDialog()?.querySelector('.board-notice') ?? byId('board-notice');
    target.dataset.error = String(error);
    target.textContent = message;
  }

  window.showTaskBoardNotice = showNotice;

  function readArray(get, error) {
    try {
      const data = JSON.parse(get());
      if (Array.isArray(data)) return data;
    } catch {
      // A missing or malformed bridge response cannot stand in for a successful read.
    }
    showNotice(error, true);
    return null;
  }

  function writeId(save, error) {
    try {
      const id = save();
      if (id) return id;
    } catch {
      // A bridge error and an explicit write failure need the same visible message.
    }
    showNotice(error, true);
    return null;
  }

  function showDialog(dialog) {
    drag.cancel();
    showNotice('');
    dialog.querySelector('.board-notice').textContent = '';
    dialog.showModal();
  }

  function setVisible(visible) {
    if (board.hidden === !visible) return;
    if (!visible) drag.cancel();
    board.hidden = !visible;
    Board.boardOpen(visible);
  }

  window.closeTaskBoard = () => {
    if (drag.cancel()) return;
    const dialog = activeDialog();
    if (dialog) {
      dialog.close();
      return;
    }
    if (board.hidden) return;
    boardIntent = false;
    setVisible(false);
    roster.hidden = false;
    opener.focus();
  };

  window.suspendTaskBoard = () => {
    activeDialog()?.close();
    setVisible(false);
  };

  window.restoreTaskBoard = () => {
    if (!boardIntent) return false;
    if (board.hidden) {
      setVisible(true);
      refreshBoard();
      boardTitle.focus();
    }
    return true;
  };

  function refreshBoard() {
    showNotice('');
    fillAgents(agentFilter, true);
    const projects = readArray(() => Board.listProjects(), 'Could not load projects.');
    projectSelect.replaceChildren();
    if (projects) {
      for (const project of projects) addOption(projectSelect, project.id, project.name);
      if (!projects.some(project => project.id === projectId)) projectId = projects[0]?.id ?? '';
    }
    projectSelect.disabled = !projects?.length;
    projectSelect.value = projectId;
    newTask.disabled = !projects || !projectId;
    if (projects && projectId) {
      renderTasks();
    } else {
      columns.hidden = true;
      columns.replaceChildren();
      empty.hidden = !projects;
      empty.textContent = 'Create a project to start adding tasks.';
    }
  }

  function cardButton(label, task, action, opensDialog = false) {
    const button = element('button', label, 'utility');
    button.type = 'button';
    button.setAttribute('aria-label', `${label}: ${task.title}`);
    if (opensDialog) button.setAttribute('aria-haspopup', 'dialog');
    button.addEventListener('click', action);
    return button;
  }

  function saveTask(id, values) {
    const [title, ...rest] = values;
    return writeId(() => Board.saveTask(projectId, id, title, ...rest), 'Could not save the task.');
  }

  function moveTask(task, status) {
    showNotice('');
    const id = saveTask(task.id, taskFields.map(name => name === 'status' ? status : task[name]));
    if (!id) return false;
    if (renderTasks(id)) showNotice(`Task moved to ${statuses.get(status)}.`);
    return true;
  }

  function renderCard(task, index) {
    const article = element('article', undefined, 'board-card');
    // Creation order is stable across project reloads, status changes and filtering.
    article.style.setProperty('--card-hue', (20 + index * 137.508) % 360);
    drag.register(article, task);
    article.append(element('h3', task.title), element('p', agentName(task.agent), 'board-assignee'));
    if (task.description) article.append(element('p', task.description, 'board-card-description'));
    if (task.blockedReason) article.append(element('p', `Blocked: ${task.blockedReason}`, 'board-blocked'));
    const actions = element('div', undefined, 'board-actions');
    const edit = cardButton('Edit', task, () => openTaskEditor(task), true);
    const open = cardButton('Open console', task, () => {
      showNotice('');
      Board.openConsole(task.id);
    });
    open.disabled = !sshCards.has(task.agent);
    actions.append(edit, cardButton('History', task, () => openHistory(task), true),
      cardButton('Copy task', task, () => {
        showNotice('');
        Board.copyTask(task.id);
      }), open);
    article.append(actions);
    return { article, edit };
  }

  function renderTasks(focusId) {
    drag.cancel();
    const tasks = readArray(() => Board.listTasks(projectId), 'Could not load tasks for this project.');
    columns.replaceChildren();
    columns.hidden = !tasks;
    empty.hidden = true;
    if (!tasks) return false;
    const filter = agentFilter.value;
    const groups = new Map([...statuses.keys()].map(id => [id, []]));
    for (let index = 0; index < tasks.length; index++) {
      const task = tasks[index];
      if (filter === '*' || task.agent === filter) groups.get(task.status).push(index);
    }
    let nextFocus;
    for (const [id, label] of statuses) {
      const section = element('section', undefined, 'board-column');
      section.dataset.status = id;
      const members = groups.get(id);
      const heading = element('h2', `${label} (${members.length})`);
      heading.id = `board-status-${id}`;
      section.setAttribute('aria-labelledby', heading.id);
      section.append(heading);
      const cards = element('div', undefined, 'board-cards');
      if (!members.length) cards.append(element('p', 'No tasks', 'board-column-empty'));
      for (const index of members) {
        const task = tasks[index];
        const { article, edit } = renderCard(task, index);
        cards.append(article);
        if (task.id === focusId) nextFocus = edit;
      }
      section.append(cards);
      columns.append(section);
    }
    if (nextFocus) {
      nextFocus.closest('.board-column').scrollIntoView({ block: 'nearest', inline: 'start' });
      nextFocus.focus({ preventScroll: true });
    } else if (focusId) {
      agentFilter.focus();
    }
    return true;
  }

  function openTaskEditor(task) {
    editingId = task?.id ?? '';
    byId('board-task-title').textContent = task ? 'Edit task' : 'New task';
    byId('board-task-status').hidden = !task;
    fillAgents(field('agent'), false, task?.agent ?? '');
    for (const name of taskFields) {
      if (name !== 'agent') field(name).value = task?.[name] ?? (name === 'status' ? 'pending' : '');
    }
    showDialog(taskEditor);
  }

  function openHistory(task) {
    byId('board-history-task').textContent = task.title;
    const list = byId('board-history-events');
    list.replaceChildren();
    showDialog(history);
    const events = readArray(() => Board.taskHistory(task.id), 'Could not load task history.');
    if (!events) return;
    if (!events.length) {
      showNotice('No history yet.');
      return;
    }
    const kinds = {
      created: 'Task created', agent: 'Agent changed', status: 'Status changed',
      blocked: 'Blocked reason updated', result: 'Result updated', details: 'Task details updated',
    };
    for (const event of events) {
      const item = element('li');
      const time = element('time', dateFormat.format(event.at));
      time.dateTime = new Date(event.at).toISOString();
      item.append(element('strong', kinds[event.kind]), time);
      for (const [key, label] of [['from', 'Before'], ['to', 'After']]) {
        if (!(key in event)) continue;
        const value = event[key];
        const text = event.kind === 'agent' ? agentName(value)
          : event.kind === 'status' ? statuses.get(value) ?? value : value;
        const line = element('p');
        line.append(element('span', `${label}: `), element('span', text || 'None'));
        item.append(line);
      }
      list.append(item);
    }
  }

  opener.addEventListener('click', () => {
    roster.hidden = true;
    boardIntent = true;
    window.restoreTaskBoard();
  });
  byId('close-task-board').addEventListener('click', window.closeTaskBoard);
  for (const dialog of dialogs) {
    dialog.querySelector('[data-board-dismiss]').addEventListener('click', () => dialog.close());
  }
  byId('board-new-project').addEventListener('click', () => {
    projectForm.reset();
    showDialog(projectEditor);
  });
  projectForm.addEventListener('submit', event => {
    event.preventDefault();
    const input = projectForm.elements.namedItem('name');
    const name = input.value.trim();
    if (!name) {
      showNotice('Enter a project name.', true);
      input.focus();
      return;
    }
    const id = writeId(() => Board.createProject(name), 'Could not create the project.');
    if (!id) return;
    projectEditor.close();
    projectId = id;
    columns.scrollLeft = 0;
    refreshBoard();
  });
  fillStatuses(field('status'));
  newTask.addEventListener('click', () => openTaskEditor());
  taskForm.addEventListener('submit', event => {
    event.preventDefault();
    const values = taskFields.map(name => field(name).value);
    values[0] = values[0].trim();
    if (!values[0]) {
      showNotice('Enter a task title.', true);
      field('title').focus();
      return;
    }
    const id = saveTask(editingId, values);
    if (!id) return;
    taskEditor.close();
    if (renderTasks(id)) {
      showNotice(agentFilter.value === '*' || agentFilter.value === field('agent').value
        ? 'Task saved.' : 'Task saved. It does not match the current agent filter.');
    }
  });
  projectSelect.addEventListener('change', () => {
    projectId = projectSelect.value;
    columns.scrollLeft = 0;
    showNotice('');
    renderTasks();
  });
  roster.addEventListener('agentrosterchange', () => {
    if (board.hidden) return;
    fillAgents(agentFilter, true);
    if (taskEditor.open) fillAgents(field('agent'), false);
    if (!projectSelect.disabled) renderTasks();
  });
  agentFilter.addEventListener('change', () => {
    if (!projectSelect.disabled) {
      showNotice('');
      renderTasks();
    }
  });
})();
