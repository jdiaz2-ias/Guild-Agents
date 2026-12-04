(() => {
  const editor = document.getElementById('agent-editor');
  const wardrobe = document.getElementById('wardrobe');
  const itemEditor = document.getElementById('item-editor');
  const error = document.getElementById('agent-editor-error');
  const form = document.getElementById('agent-editor-form');
  const { agent, displayName, description, accent } = form.elements;
  const titleLabel = document.getElementById('agent-editor-title');
  const note = document.getElementById('agent-editor-note');
  const sshNote = note.textContent;
  const previewOptions = document.getElementById('agent-preview-options');
  const reset = document.getElementById('reset-agent-editor');
  const save = document.getElementById('save-agent');
  const grid = document.getElementById('agent-grid');
  const managedTemplate = document.getElementById('managed-agent-template');
  let adding = false;
  const launchOptions = document.getElementById('agent-launch-options');
  const workspacePath = document.getElementById('agent-workspace-path');
  const modelOutput = document.getElementById('agent-model-name');
  const chooseWorkspace = document.getElementById('choose-agent-workspace');
  const chooseModel = document.getElementById('choose-agent-model');
  let workspace = '';
  const QUICK_LIMIT = 5;
  const quickList = document.getElementById('quick-actions-list');
  const quickAdd = document.getElementById('quick-action-add');
  const quickTemplate = document.getElementById('quick-actions-template');
  const quickActions = new Map();

  function loadQuickActions(id) {
    if (!quickActions.has(id)) {
      try {
        quickActions.set(id, JSON.parse(Ssh.loadQuickActions(id)));
      } catch {
        quickActions.set(id, []);
      }
    }
    quickList.replaceChildren();
    for (const action of quickActions.get(id) ?? []) addQuickRow(action);
    if (!quickList.children.length) addQuickRow();
  }

  function addQuickRow(value = '') {
    if (quickList.children.length >= QUICK_LIMIT) return;
    const row = document.createElement('div');
    row.className = 'quick-action-row';
    const input = document.createElement('input');
    input.type = 'text';
    input.maxLength = 240;
    input.placeholder = 'e.g. Run the Android tests';
    input.value = value;
    input.addEventListener('input', () => syncQuickButton());
    const remove = document.createElement('button');
    remove.type = 'button';
    remove.className = 'utility quick-action-remove';
    remove.textContent = '×';
    remove.setAttribute('aria-label', 'Remove quick action');
    remove.addEventListener('click', () => {
      row.remove();
      syncQuickButton();
    });
    row.append(input, remove);
    quickList.append(row);
    syncQuickButton();
    return row;
  }

  function syncQuickButton() {
    quickAdd.disabled = quickList.children.length >= QUICK_LIMIT;
    quickAdd.textContent = quickList.children.length >= QUICK_LIMIT
      ? `Action limit reached (${QUICK_LIMIT}/${QUICK_LIMIT})` : '+ Add action';
  }

  quickAdd.addEventListener('click', () => addQuickRow());

  function saveQuickActions(id) {
    const actions = [...quickList.querySelectorAll('input')]
      .map(input => input.value.trim())
      .filter(Boolean);
    quickActions.set(id, actions);
    Ssh.saveQuickActions(id, JSON.stringify(actions));
  }

  let launchModel = '';

  function showError(message) {
    error.textContent = message;
    error.hidden = !message;
  }

  function setWorkspace(path) {
    workspace = path ?? '';
    workspacePath.textContent = workspace || 'Not selected';
  }
  function setModel(value) {
    launchModel = value ?? '';
    modelOutput.textContent = launchModel || 'Not selected';
  }
  window.setAgentWorkspace = path => {
    if (editor.open && !launchOptions.hidden) {
      setWorkspace(path);
      showError('');
    }
  };
  window.setAgentModel = value => {
    if (editor.open && !launchOptions.hidden) {
      setModel(value);
      showError('');
    }
  };
  chooseWorkspace.addEventListener('click', () => Ssh.chooseAgentWorkspace());
  chooseModel.addEventListener('click', () => Ssh.chooseAgentModel(launchModel));
  const saveLaunch = document.getElementById('save-agent-launch');
  saveLaunch.addEventListener('click', () => {
    if (!workspace && !launchModel) {
      showError('Choose a folder or a model to update.');
      return;
    }
    showError('');
    saveLaunch.disabled = true;
    Ssh.updateAgentLaunch(agent.value, workspace, launchModel);
  });
  window.agentLaunchUpdated = (id, failure) => {
    saveLaunch.disabled = false;
    if (!editor.open || adding || agent.value !== id) return;
    if (failure) showError(failure);
    else {
      setWorkspace('');
      setModel('');
      note.textContent = 'Saved on your Mac. Changes apply the next time you start this agent.';
    }
  };
  const entries = new Map();

  function registerProfile(card, saved, managed = false) {
    const id = card.dataset.agent;
    const [title, summary] = card.querySelector('.agent-label').children;
    const defaults = { displayName: title.textContent, description: summary.textContent };
    const option = new Option(id, id);
    const entry = { card, title, summary, defaults, option, managed };
    entries.set(id, entry);
    agent.add(option);
    title.id = `agent-name-${id}`;
    if (saved) showProfile(entry, saved);
  }

  function registerOrchestratedProfile(card) {
    const saved = Ssh.loadAgentProfile(card.dataset.agent);
    registerProfile(card, saved == null ? null : JSON.parse(saved));
  }
  window.registerOrchestratedProfile = registerOrchestratedProfile;
  for (const card of sshCards.values()) registerOrchestratedProfile(card);

  window.forgetOrchestratedProfile = id => {
    const entry = entries.get(id);
    if (editor.open && !adding && agent.value === id) editor.close();
    entry?.option.remove();
    entries.delete(id);
    quickActions.delete(id);
  };

  function addManagedCard(id, profile) {
    const tile = managedTemplate.content.firstElementChild.cloneNode(true);
    const card = tile.firstElementChild;
    card.dataset.agent = id;
    registerProfile(card, profile, true);
    registerSshCard(card);
    if (!profile.workspace || !profile.model) updateCardStatus(card, 'setup');
    registerAgentWardrobe(card);
    tile.querySelector('.delete-agent').addEventListener('click', () => Ssh.confirmDeleteManagedAgent(id));
    grid.append(tile);
    return card;
  }

  window.removeManagedAgent = id => {
    const entry = entries.get(id);
    if (!entry?.managed) return;
    sshCards.delete(id);
    entry.card.parentElement.remove();
    entry.option.remove();
    entries.delete(id);
    forgetAgentWardrobe(id);
    scheduleIdle();
    roster.dispatchEvent(new Event('agentrosterchange'));
    document.querySelector('#settings summary').focus({ preventScroll: true });
  };

  for (const profile of JSON.parse(Ssh.listManagedAgents())) addManagedCard(profile.id, profile);

  function loadFields() {
    const { card, title, summary, managed, workspace: savedWorkspace, launchModel: savedModel } = entries.get(agent.value);
    setWorkspace(savedWorkspace);
    setModel(savedModel);
    displayName.setCustomValidity('');
    showError('');
    displayName.value = title.textContent;
    description.value = summary.textContent;
    accent.value = card.dataset.accentTheme ?? '';
    loadQuickActions(agent.value);
    setEditorMode(managed);
  }

  function showProfile(entry, profile) {
    entry.workspace = profile.workspace;
    entry.launchModel = profile.model;
    const id = entry.card.dataset.agent;
    entry.title.textContent = profile.displayName;
    entry.summary.textContent = profile.description;
    entry.summary.hidden = !profile.description;
    entry.option.textContent = entry.managed || profile.displayName === id ? profile.displayName : `${profile.displayName} (${id})`;
    if (entry.managed) entry.card.parentElement.querySelector('.delete-agent')
      .setAttribute('aria-label', `Delete agent: ${profile.displayName}`);
  }

  function applyAccent(entry, theme) {
    if (theme) entry.card.dataset.accentTheme = theme;
    else delete entry.card.dataset.accentTheme;
  }

  function setEditorMode(managed) {
    titleLabel.textContent = adding ? 'Add agent' : 'Edit agent';
    note.textContent = adding ? 'Choose a workspace and model to save and start this agent on your Mac.'
      : managed ? 'Workspace and model changes take effect the next time you start this agent.'
        : `${sshNote} Choose a folder or model to update its launcher on the Mac. Unselected values stay unchanged.`;
    launchOptions.hidden = false;
    saveLaunch.hidden = adding || managed;
    previewOptions.hidden = managed;
    reset.hidden = managed;
    save.textContent = adding ? 'Save and start' : 'Save agent';
  }

  function syncDialogState() {
    Ssh.agentEditorOpen(editor.open || wardrobe.open);
  }

  function openEditor(id, message = '') {
    if (!entries.size || (id && !entries.has(id))) return;
    adding = false;
    if (id) agent.value = id;
    agent.closest('label').hidden = Boolean(id);
    loadFields();
    showError(message);
    editor.showModal();
    syncDialogState();
  }

  function openCreate() {
    adding = true;
    setWorkspace('');
    setModel('');
    displayName.value = description.value = '';
    displayName.setCustomValidity('');
    showError('');
    agent.closest('label').hidden = true;
    setEditorMode(true);
    editor.showModal();
    syncDialogState();
  }

  window.agentDisplayName = id => entries.get(id)?.title.textContent ?? id;
  window.openAgentProfile = openEditor;
  window.editManagedAgent = (id, message) => openEditor(id, message);
  window.closeAgentEditor = (all = false) => {
    if (editor.open) {
      editor.close();
      if (!all) return;
    }
    if (itemEditor.open) {
      itemEditor.close();
      if (!all) return;
    }
    if (wardrobe.open) wardrobe.close();
  };
  wardrobe.addEventListener('close', syncDialogState);
  editor.addEventListener('close', syncDialogState);
  document.getElementById('edit-agents').addEventListener('click', () => openEditor());
  document.getElementById('add-agent').addEventListener('click', openCreate);
  const addCard = document.getElementById('add-agent-card');
  const addHint = document.getElementById('add-agent-hint');
  const TEAM_LIMIT = 10;
  function syncAddCard() {
    const full = sshCards.size >= TEAM_LIMIT;
    addCard.disabled = full;
    addHint.textContent = full ? `Guild full · ${sshCards.size}/${TEAM_LIMIT}` : `New guild member · ${sshCards.size}/${TEAM_LIMIT}`;
  }
  addCard.addEventListener('click', () => { if (!addCard.disabled) { playTap(); openCreate(); } });
  roster.addEventListener('agentrosterchange', syncAddCard);
  syncAddCard();
  document.getElementById('cancel-agent-edit').addEventListener('click', () => editor.close());
  reset.addEventListener('click', () => {
    const defaults = entries.get(agent.value).defaults;
    displayName.value = defaults.displayName;
    description.value = defaults.description;
    accent.value = '';
    displayName.setCustomValidity('');
    showError('');
  });
  agent.addEventListener('change', loadFields);
  displayName.addEventListener('input', () => displayName.setCustomValidity(''));
  form.addEventListener('submit', event => {
    event.preventDefault();
    const name = displayName.value.trim();
    if (!name) {
      displayName.setCustomValidity('Enter a display name.');
      displayName.reportValidity();
      return;
    }
    const details = description.value.trim();
    const managed = adding || entries.get(agent.value).managed;
    if (managed && (!workspace || !launchModel)) {
      showError(!workspace ? 'Choose a workspace on your Mac.' : 'Choose an AI model.');
      (workspace ? chooseModel : chooseWorkspace).focus();
      return;
    }
    if (adding) {
      if (!workspace || !launchModel) {
        showError(!workspace ? 'Choose a workspace on your Mac.' : 'Choose an AI model.');
        (workspace ? chooseModel : chooseWorkspace).focus();
        return;
      }
      if (!Ssh.createOrchestratedAgent(name, launchModel, workspace)) {
        showError('Could not create the agent on the Mac. Check the SSH connection and try again.');
        return;
      }
      editor.close();
      Ssh.refresh(true);
      return;
    }
    if (!Ssh.saveAgentProfile(agent.value, name, details, managed ? workspace : '', managed ? launchModel : '')) {
      showError('Could not save agent details. Try again.');
      return;
    }
    const entry = entries.get(agent.value);
    showProfile(entry, { displayName: name, description: details, workspace: managed ? workspace : '', model: managed ? launchModel : '' });
    if (!managed) applyAccent(entry, accent.value);
    else if (entry.card.dataset.status === 'setup') {
      updateCardStatus(entry.card);
      Ssh.refresh(false);
    }
    editor.close();
    saveQuickActions(agent.value);
    roster.dispatchEvent(new Event('agentrosterchange'));
  });
  window.getQuickActions = id => {
    if (!quickActions.has(id)) {
      try { quickActions.set(id, JSON.parse(Ssh.loadQuickActions(id))); }
      catch { quickActions.set(id, []); }
    }
    return quickActions.get(id) ?? [];
  };
})();
