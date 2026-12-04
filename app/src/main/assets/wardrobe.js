(() => {
  const dialog = document.getElementById('wardrobe');
  const form = document.getElementById('wardrobe-form');
  const title = document.getElementById('wardrobe-title');
  let selectedAgent;
  const preview = document.getElementById('outfit-preview');
  const error = document.getElementById('outfit-error');
  const itemEditor = document.getElementById('item-editor');
  const itemForm = document.getElementById('item-editor-form');
  const itemTitle = document.getElementById('item-editor-title');
  const itemChoice = document.getElementById('item-choice');
  const itemPreview = document.getElementById('item-preview');
  const colorField = document.getElementById('item-colors');
  const colorName = document.getElementById('item-color-name');
  let activeItem;
  const itemColors = {
    slate: ['Slate', '#8495a8'],
    moss: ['Moss', '#83a087'],
    bronze: ['Bronze', '#bd976d'],
    plum: ['Plum', '#a38ba8'],
    charcoal: ['Charcoal', '#626674'],
    ivory: ['Ivory', '#d8ceb8'],
    clay: ['Clay', '#bc8071'],
    indigo: ['Indigo', '#747fba'],
    teal: ['Teal', '#648f91'],
    ochre: ['Ochre', '#bda465'],
  };
  const catalog = {
    skin: ['Skin tone', { peach: ['Peach', '#f5bf9a'], sand: ['Sand', '#dc9d70'], bronze: ['Bronze', '#ac6c49'], umber: ['Umber', '#75432f'], espresso: ['Espresso', '#512e26'] }],
    eyes: ['Eyes', {
      classic: ['Classic', '<path d="M29 56q0-9 8-9t8 9v4H29zm26 0q0-9 8-9t8 9v4H55z" fill="#fff6e5"/><path d="M38 52v5m24-5v5" stroke-width="4"/>'],
      expressive: ['Expressive', '<path d="M30 47q7-5 14-2m12 0q7-3 14 2" fill="none"/><path d="M31 58q-3-10 6-11 8 0 8 10l-2 2H33zm38 0q3-10-6-11-8 0-8 10l2 2h10z" fill="#fff9ed" stroke-width="2.2"/><ellipse cx="40" cy="54" rx="3.2" ry="5" fill="#262033" stroke="none"/><ellipse cx="60" cy="54" rx="3.2" ry="5" fill="#262033" stroke="none"/>'],
      focused: ['Focused', '<path d="M29 49l15 4m12 0 15-4" fill="none"/><path d="m30 51 14 4-3 5h-8zM70 51l-14 4 3 5h8z" fill="#fff6e5"/><path d="M39 55v3m22-3v3" stroke-width="3.6"/>'],
      cheerful: ['Cheerful', '<path d="M30 57q7-12 14 0m12 0q7-12 14 0" fill="none" stroke-width="3.2"/>'],
      dots: ['Minimal', '<path d="M37 51v5m26-5v5" fill="none"/>'],
    }],
    body: ['Clothing', {
      tunic: ['Tunic', '<path d="M31 70h38l9 28-28 7-28-7z" fill="COLOR"/><path d="m39 72 11 15 11-15m-34 22h46" fill="none" stroke="#efd8a3"/>'],
      armor: ['Armor', '<path d="M32 70h36l10 14-11 6-3 12H36l-3-12-11-6z" fill="#8093a9"/><path d="m37 76 13 9 13-9-5 18H42z" fill="COLOR"/>'],
      robe: ['Arcane robe', '<path d="M32 71h36l11 15-9 8 5 12H25l5-12-9-8z" fill="#583d83"/><path d="m39 73 11 12 11-12-5 33H44z" fill="COLOR"/><path d="m50 89 4 5-4 5-4-5z" fill="#eec979"/>'],
      ranger: ['Ranger jacket', '<path d="M31 73h38l9 13-12 3 3 15H31l3-15-12-3z" fill="#4b7257"/><path d="m39 73 11 8 11-8v11l-11 5-11-5z" fill="COLOR"/><path d="m32 87 35 12m-37 0h40" fill="none" stroke="#c59b62" stroke-width="4"/><rect x="46" y="96" width="8" height="6" rx="1" fill="#ecc773"/>'],
      coat: ['Captain’s coat', '<path d="M31 72h38l9 16-12 3 6 16-22-4-22 4 6-16-12-3z" fill="COLOR"/><path d="m37 73 13 11 13-11-5 18-8 10-8-10z" fill="#f0d7a5"/><path d="M32 93h8m20 0h8m-33 6h7m16 0h7" fill="none" stroke="#f2c869"/>'],
    }],
    boots: ['Boots', { leather: ['Leather', '<path d="M32 97h15v14H27v-6zm21 0h15l5 8v6H53z" fill="#634437"/>'], steel: ['Steel', '<path d="M32 95h15v16H25v-6zm21 0h15l7 10v6H53z" fill="#91a6b9"/><path d="M27 105h18m10 0h18"/>' ] }],
    gloves: ['Gloves', { bare: ['None', '<circle cx="24" cy="88" r="6" fill="SKIN"/><circle cx="76" cy="88" r="6" fill="SKIN"/>'], leather: ['Leather', '<circle cx="24" cy="88" r="7" fill="#71463b"/><circle cx="76" cy="88" r="7" fill="#71463b"/>'], steel: ['Steel', '<rect x="17" y="81" width="14" height="14" rx="4" fill="#91a6b9"/><rect x="69" y="81" width="14" height="14" rx="4" fill="#91a6b9"/>' ] }],
    beard: ['Beard', {
      none: ['None', ''],
      short: ['Short', '<path d="M29 56q3 8 11 10 5-5 10-2 5-3 10 2 8-2 11-10-1 14-11 19-10 6-20 0-10-5-11-19z" fill="HAIR"/><path d="M43 70q7 3 14 0" fill="none" stroke="#f3c390" stroke-width="1.5"/>'],
      braided: ['Braided', '<path d="M29 56q4 8 12 10 4-5 9-3 5-2 9 3 8-2 12-10-2 15-14 20l-2 8-5 6-5-6-2-8q-12-5-14-20z" fill="HAIR"/><path d="M42 70q8 4 16 0m-13 7 10 4m-10 1 8 4" fill="none" stroke="#e9aa78" stroke-width="1.5"/><path d="M46 85h8" stroke="#efc675" stroke-width="2"/>'],
      pointed: ['Pointed', '<path d="M30 58q5 7 12 7 4-3 8-1 4-2 8 1 7 0 12-7-1 11-10 16l-10 12-10-12q-9-5-10-16z" fill="HAIR"/><path d="M43 69q7 3 14 0m-7 5v6" fill="none" stroke="#ecba8a" stroke-width="1.4"/>'],
    }],
    hat: ['Hat / helmet', {
      none: ['None', ''],
      hood: ['Hood', '<path d="M18 51Q12 24 50 9q38 15 32 42L67 37q-17-17-34 0z" fill="COLOR"/>'],
      cap: ['Cap', '<path d="M22 39Q24 13 50 13t28 26Q50 31 22 39z" fill="COLOR"/><path d="M19 38q31-9 62 0l-3 6q-28-5-56 0z" fill="#edbc68"/>'],
      wizard: ['Wizard hat', '<path d="M20 33Q31 27 34 17 42 1 63 4l14 3-15 6 9 17q22 2 23 8 1 8-42 7-43 0-46-6-1-4 14-6z" fill="#653fa0"/><path d="M15 36q19 1 23-14Q45 8 63 7l-12 5q-8 8-10 20z" fill="#a580dc" stroke="none"/><path d="M20 33q22 5 51-3l7 6q-25 10-62 3z" fill="#3a295c"/><path d="m52 28 6 5-4 7-7-4z" fill="#efc675" stroke-width="1.5"/><path d="m47 12 1 3 3 1-3 1-1 3-1-3-3-1 3-1zm12 6 1 3 3 1-3 1-1 3-1-3-3-1 3-1z" fill="#fff0b3" stroke="none"/>'],
      knight: ['Knight helmet', '<path d="M16 41Q17 12 50 10q33 2 34 31l-4 21-9 5 1-24H28l1 24-9-5z" fill="#9db3c5"/><path d="M20 37h60v7H20z" fill="#5b6f88"/><path d="M46 13h8v31h-8z" fill="#d8e6ef"/>'],
      horned: ['Horned helmet', '<path d="M25 37Q8 33 7 13q10 10 22 11m46 13q17-4 18-24-10 10-22 11" fill="#f6e1b8"/><path d="M18 42Q20 14 50 13q30 1 32 29l-9 4q-23-7-46 0z" fill="#71859d"/><path d="M18 39q32-9 64 0l-3 7q-29-6-58 0z" fill="#dca45b"/><path d="m50 23 6 8-6 10-6-10z" fill="#d9e8ee"/>'],
      plumed: ['Plumed helmet', '<path d="M49 24Q45 4 65 4q10 0 16 9-14-4-24 13z" fill="#d16a66"/><path d="M20 40q1-25 30-26 28 1 30 26l-6 14-3-12H29l-3 12z" fill="#aabacb"/><path d="m20 38 30-7 30 7-2 7-28-6-28 6z" fill="#eac574"/>'],
    }],
    prop: ['Weapon / hand item', {
      none: ['None', ''],
      sword: ['Sword', '<path d="m78 82 8-37 7-7 1 10-11 36z" fill="#dae8ee"/><path d="m74 79 14 4m-8-1-4 15" fill="none" stroke="var(--item-color, #e4b567)" stroke-width="4"/>'],
      staff: ['Staff', '<path d="m74 108 13-58" stroke="#875844" stroke-width="5"/><circle cx="88" cy="46" r="8" fill="var(--item-color, #9be6d7)"/>'],
      moonstaff: ['Moon staff', '<path d="m74 110 12-56" stroke="#8b5e70" stroke-width="4"/><path d="M90 39q-12 1-13 11-1 11 11 12 9 0 12-9-10 6-14-2-3-6 4-12z" fill="var(--item-color, #e5c4ff)"/><path d="m95 41 1 3 3 1-3 1-1 3-1-3-3-1 3-1z" fill="#fff0b3" stroke="none"/>'],
      broadsword: ['Knight’s broadsword', '<path d="m75 81 7-38 10-12 6 15-11 39z" fill="#c9dce8"/><path d="m82 77 10-35" stroke="#7396ae"/><path d="m73 79 17 5m-10-3-5 19" stroke="var(--item-color, #e2b26a)" stroke-width="5"/>'],
      rapier: ['Gilded rapier', '<path d="m80 79 15-39-11 41z" fill="#f5eacb"/><path d="M74 81q5-8 13-1-1 10-9 11m2-9-6 16" fill="none" stroke="var(--item-color, #ecc36e)" stroke-width="3.5"/>'],
      crystal: ['Crystal sword', '<path d="m76 80 4-25 10-16 7 17-11 27z" fill="var(--item-color, #86dce9)"/><path d="m90 44-3 16-8 17m8-17 7-4" fill="none" stroke="#e1fdff"/><path d="m73 79 15 5m-8-3-4 17" stroke="#ab8fda" stroke-width="4"/>'],
    }],
    accessory: ['Off-hand accessory', {
      none: ['None', ''],
      shield: ['Round shield', '<circle cx="20" cy="92" r="15" fill="#e0b875"/><circle cx="20" cy="92" r="11" fill="var(--item-color, COLOR)"/><path d="m20 85 5 7-5 7-5-7z" fill="#f5dca5"/>'],
      lantern: ['Lantern', '<path d="M14 91v-6q5-5 10 0v6" fill="none"/><path d="M12 92h14l2 13-3 4H13l-3-4z" fill="var(--item-color, #ffd682)"/><path d="M12 93h14m-13 13h12m-6-12v11" fill="none" stroke="#896345"/>'],
      grimoire: ['Spellbook', '<rect x="8" y="87" width="22" height="25" rx="3" fill="var(--item-color, #523d79)" transform="rotate(-12 19 100)"/><path d="m18 93 5 6-3 6-5-5z" fill="#edc978"/>'],
      potion: ['Alchemist’s potion', '<path d="M15 86h10v10l6 7q3 7-5 8H13q-8-1-5-8l7-7z" fill="#a780d0"/><path d="M11 103q8 3 18-1l1 4q0 3-5 3H14q-5 0-3-6z" fill="var(--item-color, #74e3c6)" stroke="none"/><path d="M14 84h12v5H14z" fill="#e4b27d"/><path d="m15 100-2 4" stroke="#f9e5ff" stroke-width="1.5"/>'],
      lute: ['Lute', '<path d="m17 99 11-26 4 2-9 27" fill="#d39a64"/><ellipse cx="16" cy="100" rx="9" ry="12" transform="rotate(24 16 100)" fill="var(--item-color, #e6ad69)"/><circle cx="17" cy="98" r="3" fill="#705044"/><path d="m15 104 14-27" stroke="#ffe2a3" stroke-width="1"/>'],
    }],
  };
  const palettes = {
    erick: ['#347a79', '#a44839'], suna: ['#8054ac', '#633a68'], senai: ['#457799', '#242638'],
    ezequielo: ['#9d5a3c', '#473129'], leo: ['#aa792f', '#674535'], debbie: ['#a54e79', '#503356'],
  };
  const fallbackPalette = ['#6860b7', '#463554'];
  const figureStroke = 'stroke="#262033" stroke-width="2.4" stroke-linejoin="round" stroke-linecap="round"';
  const itemSlots = {
    prop: { viewBox: '68 27 36 88' },
    accessory: { viewBox: '0 69 42 48' },
  };
  const entries = new Map();
  const options = new Map();
  const outfitOptions = document.getElementById('outfit-options');
  for (const [key, [title, pieces]] of Object.entries(catalog)) {
    if (Object.hasOwn(itemSlots, key)) continue;
    const label = document.createElement('label');
    label.textContent = title;
    const select = document.createElement('select');
    select.name = key;
    select.add(new Option('Agent default', ''));
    for (const [id, [name]] of Object.entries(pieces)) select.add(new Option(name, id));
    label.append(select);
    outfitOptions.append(label);
    options.set(key, select);
  }
  const itemControls = document.createElement('div');
  itemControls.className = 'item-controls';
  for (const [key, slot] of Object.entries(itemSlots)) {
    const [label] = catalog[key];
    const control = document.createElement('div');
    control.className = 'item-control';
    const caption = document.createElement('span');
    caption.textContent = label;
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'utility';
    button.dataset.item = key;
    button.setAttribute('aria-haspopup', 'dialog');
    button.addEventListener('click', () => openItemEditor(key, slot));
    slot.button = button;
    control.append(caption, button);
    itemControls.append(control);
  }
  outfitOptions.append(itemControls);

  const swatches = document.getElementById('item-swatches');
  for (const [key, [name, color]] of Object.entries(itemColors)) {
    const label = document.createElement('label');
    label.className = 'item-swatch';
    label.title = name;
    const input = document.createElement('input');
    input.type = 'radio';
    input.name = 'itemColor';
    input.value = key;
    input.setAttribute('aria-label', name);
    const square = document.createElement('span');
    square.style.setProperty('--swatch', color);
    label.append(input, square);
    swatches.append(label);
  }
  const colorChoice = itemForm.elements.namedItem('itemColor');

  function decode(raw) {
    const result = {};
    try {
      const stored = JSON.parse(raw);
      for (const [key, [, pieces]] of Object.entries(catalog)) {
        if (!Object.hasOwn(pieces, stored?.[key])) continue;
        const item = stored[key];
        result[key] = item;
        const colorKey = `${key}Color`;
        if (Object.hasOwn(itemSlots, key) && hasItem(item) && Object.hasOwn(itemColors, stored[colorKey])) {
          result[colorKey] = stored[colorKey];
        }
      }
    } catch (error) {
      if (!(error instanceof SyntaxError)) throw error;
    }
    return result;
  }

  function hasItem(value) {
    return Boolean(value && value !== 'none');
  }

  function itemColorStyle(choice) {
    return choice ? ` style="--item-color:${itemColors[choice][1]}"` : '';
  }

  function setItem(key, slot, item, color) {
    const [label, pieces] = catalog[key];
    slot.item = item;
    slot.color = hasItem(item) ? color : '';
    slot.button.textContent = item ? pieces[item][0] : 'Agent default';
    slot.button.setAttribute('aria-label', `${label}: ${slot.button.textContent}`);
  }

  function openItemEditor(key, slot) {
    activeItem = key;
    const [label, pieces] = catalog[key];
    itemTitle.textContent = label;
    itemChoice.replaceChildren(new Option('Agent default', ''));
    for (const [id, [name]] of Object.entries(pieces)) itemChoice.add(new Option(name, id));
    itemChoice.value = slot.item;
    colorChoice.value = slot.color;
    renderItemPreview();
    itemEditor.showModal();
  }

  function renderItemPreview() {
    const item = itemChoice.value;
    colorField.hidden = !hasItem(item);
    if (colorField.hidden) {
      itemPreview.textContent = 'Choose an item to preview its colors.';
      return;
    }
    const choice = colorChoice.value;
    colorName.textContent = `Color · ${itemColors[choice]?.[0] ?? 'Original'}`;
    const [baseColor] = palettes[selectedAgent.dataset.agent.toLowerCase()] ?? fallbackPalette;
    const art = catalog[activeItem][1][item][1].replaceAll('COLOR', baseColor);
    itemPreview.innerHTML = `<svg viewBox="${itemSlots[activeItem].viewBox}" ${figureStroke}${itemColorStyle(choice)}>${art}</svg>`;
  }

  itemForm.addEventListener('change', renderItemPreview);
  document.getElementById('cancel-item-edit').addEventListener('click', () => itemEditor.close());
  itemForm.addEventListener('submit', event => {
    event.preventDefault();
    setItem(activeItem, itemSlots[activeItem], itemChoice.value, colorChoice.value);
    render();
    itemEditor.close();
  });

  function draw(name, outfit) {
    name = name.toLowerCase();
    const [color, hair] = palettes[name] ?? fallbackPalette;
    const skin = catalog.skin[1][outfit.skin ?? 'peach'][1];
    const layer = (key, fallback) => catalog[key][1][outfit[key] ?? fallback][1];
    return `<svg class="outfit" viewBox="0 0 100 118" aria-hidden="true" xmlns="http://www.w3.org/2000/svg">
      <ellipse cx="50" cy="112" rx="33" ry="4" fill="#130e1d"/>
      <g class="figure" ${figureStroke}>
      ${layer('boots', 'leather')}${layer('body', 'tunic')}
      <path d="M21 47q-2-27 29-28 31 1 29 28l-5 17H26z" fill="HAIR"/>
      <path d="M25 45q8-4 12-12 14 12 38 11v11q-3 20-25 20T25 55z" fill="SKIN"/>
      <g class="eyes">${layer('eyes', name === 'erick' ? 'classic' : 'expressive')}</g>
      <path d="M45 64q5 4 10 0" fill="none"/>
      ${layer('beard', name === 'erick' ? 'braided' : 'none')}${layer('hat', 'cap')}
      <g class="prop"${itemColorStyle(outfit.propColor)}>${layer('prop', 'none')}${layer('gloves', 'bare')}</g>
      <g class="offhand"${itemColorStyle(outfit.accessoryColor)}>${layer('accessory', 'none')}</g>
      </g></svg>`.replaceAll('COLOR', color).replaceAll('SKIN', skin).replaceAll('HAIR', hair);
  }

  const workstation = `<g class="workstation" stroke-width="2" stroke-linejoin="round">
    <path d="m23 98 12-14h30l12 14-6 8H29z" fill="#7486a5"/>
    <path d="m32 94 6-7h24l6 7z" fill="#344560"/>
    <path d="M40 90h20m-23 3h26" stroke="#a9bfdd" stroke-width="1"/>
    <g class="typing-hand"><path d="M24 86q7-4 13 0l5 3q3 3-1 5l-8-2q-8 4-10-2-1-2 1-4z" fill="SKIN"/></g>
    <g class="typing-hand"><path d="M76 86q-7-4-13 0l-5 3q-3 3 1 5l8-2q8 4 10-2 1-2-1-4z" fill="SKIN"/></g>
    <path d="M33 106 25 93q-1-3 3-3h44q4 0 3 3l-8 13z" fill="#526988"/>
    <path d="M29 93h42m-42 14h42" stroke="#a9bfdd" stroke-width="1.4"/>
    <path d="m50 95 4 3-4 3-4-3z" fill="#a7ebd9" stroke="none"/>
  </g>`;

  function renderPortrait(target, id, outfit) {
    target.innerHTML = draw(id, outfit);
    if (target !== preview) {
      const svg = target.firstElementChild;
      svg.style.setProperty('--blink-period', `${4 + Math.random() * 3}s`);
      const skin = catalog.skin[1][outfit.skin ?? 'peach'][1];
      svg.querySelector('.figure').insertAdjacentHTML('beforeend', workstation.replaceAll('SKIN', skin));
    }
  }

  const editIcon = document.getElementById('wardrobe-edit-icon').content.firstElementChild;

  window.renderAgentPortrait = (target, id) => renderPortrait(target, id, entries.get(id));
  function registerWardrobe(card) {
    const id = card.dataset.agent;
    const outfit = decode(Ssh.loadOutfit(id));
    entries.set(id, outfit);
    renderPortrait(card.querySelector('.portrait'), id, outfit);
    const edit = document.createElement('button');
    edit.className = 'outfit-edit';
    edit.type = 'button';
    edit.setAttribute('aria-haspopup', 'dialog');
    edit.setAttribute('aria-labelledby', `wardrobe-edit-label agent-name-${id}`);
    edit.append(editIcon.cloneNode(true));
    card.after(edit);
    edit.addEventListener('click', () => {
      selectedAgent = card;
      updateTitle();
      loadFields(entries.get(id));
      dialog.showModal();
      Ssh.agentEditorOpen(true);
    });
    const gearIcon = document.getElementById('agent-config-icon-gear').content.firstElementChild;
    const config = document.createElement('button');
    config.className = 'outfit-edit agent-config';
    config.type = 'button';
    config.setAttribute('aria-haspopup', 'dialog');
    config.setAttribute('aria-labelledby', `agent-config-label agent-name-${id}`);
    config.append(gearIcon.cloneNode(true));
    card.after(config);
    config.addEventListener('click', () => {
      playTap();
      openAgentProfile(id);
    });
  }
  window.registerAgentWardrobe = registerWardrobe;
  window.forgetAgentWardrobe = id => entries.delete(id);
  for (const card of sshCards.values()) registerWardrobe(card);

  function draft() {
    const outfit = {};
    for (const [key, select] of options) {
      if (select.value) outfit[key] = select.value;
    }
    for (const [key, { item, color }] of Object.entries(itemSlots)) {
      if (item) outfit[key] = item;
      if (color) outfit[`${key}Color`] = color;
    }
    return outfit;
  }

  function render() {
    renderPortrait(preview, selectedAgent.dataset.agent, draft());
  }

  function loadFields(outfit) {
    for (const [key, select] of options) select.value = outfit[key] ?? '';
    for (const [key, slot] of Object.entries(itemSlots)) setItem(key, slot, outfit[key] ?? '', outfit[`${key}Color`] ?? '');
    error.hidden = true;
    render();
  }

  function updateTitle() {
    title.textContent = `${agentDisplayName(selectedAgent.dataset.agent)}’s wardrobe`;
  }

  document.getElementById('agent-editor').addEventListener('close', () => {
    if (dialog.open) updateTitle();
  });
  document.getElementById('cancel-outfit').addEventListener('click', () => dialog.close());
  document.getElementById('reset-outfit').addEventListener('click', () => loadFields({}));
  document.getElementById('outfit-options').addEventListener('change', render);
  form.addEventListener('submit', event => {
    event.preventDefault();
    const outfit = draft();
    const id = selectedAgent.dataset.agent;
    if (!Ssh.saveOutfit(id, Object.keys(outfit).length ? JSON.stringify(outfit) : '')) {
      error.hidden = false;
      return;
    }
    entries.set(id, outfit);
    renderPortrait(selectedAgent.querySelector('.portrait'), id, outfit);
    dialog.close();
  });
})();
