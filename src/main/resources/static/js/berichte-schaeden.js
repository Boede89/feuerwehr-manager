(function () {
  'use strict';

  var CATEGORIES = [
    { key: 'rescued', countId: 'personsRescued', label: 'Gerettet' },
    { key: 'injured', countId: 'personsInjured', label: 'Verletzt' },
    { key: 'recovered', countId: 'personsRecovered', label: 'Geborgen' },
    { key: 'dead', countId: 'personsDead', label: 'Verstorben' }
  ];

  function esc(text) {
    var div = document.createElement('div');
    div.textContent = text == null ? '' : String(text);
    return div.innerHTML;
  }

  function normalizeEntry(item) {
    return {
      name: item && item.name ? String(item.name) : '',
      address: item && item.address ? String(item.address) : '',
      birthdate: item && item.birthdate ? String(item.birthdate) : ''
    };
  }

  function entryHasContent(entry) {
    return Boolean(
      (entry && entry.name && String(entry.name).trim())
        || (entry && entry.address && String(entry.address).trim())
        || (entry && entry.birthdate && String(entry.birthdate).trim())
    );
  }

  function entryIdentity(entry) {
    return [
      entry && entry.name ? String(entry.name).trim().toLowerCase() : '',
      entry && entry.address ? String(entry.address).trim().toLowerCase() : '',
      entry && entry.birthdate ? String(entry.birthdate).trim().toLowerCase() : ''
    ].join('\u0001');
  }

  function flattenLegacy(parsed) {
    var persons = [];
    var seen = {};
    CATEGORIES.forEach(function (category) {
      var list = parsed && Array.isArray(parsed[category.key]) ? parsed[category.key] : [];
      list.forEach(function (item) {
        var entry = normalizeEntry(item);
        if (!entryHasContent(entry)) {
          return;
        }
        var key = entryIdentity(entry);
        if (seen[key]) {
          return;
        }
        seen[key] = true;
        persons.push(entry);
      });
    });
    return persons;
  }

  function parseInitial(raw) {
    if (!raw) {
      return emptyDetails();
    }
    try {
      var parsed = JSON.parse(raw);
      if (parsed && Array.isArray(parsed.persons)) {
        return { persons: parsed.persons.map(normalizeEntry) };
      }
      return { persons: flattenLegacy(parsed || {}) };
    } catch (e) {
      return emptyDetails();
    }
  }

  function emptyDetails() {
    return { persons: [] };
  }

  function emptyEntry() {
    return { name: '', address: '', birthdate: '' };
  }

  function maxPersonCount() {
    return CATEGORIES.reduce(function (max, category) {
      return Math.max(max, readCount(category.countId));
    }, 0);
  }

  function fitPersons(list, minCount, trimEmptyExtras) {
    var items = Array.isArray(list) ? list.map(normalizeEntry) : [];
    var target = Math.max(0, minCount);
    if (trimEmptyExtras !== false) {
      while (items.length > target && !entryHasContent(items[items.length - 1])) {
        items.pop();
      }
    }
    while (items.length < target) {
      items.push(emptyEntry());
    }
    return items;
  }

  function readCount(id) {
    var input = document.getElementById(id);
    if (!input) {
      return 0;
    }
    var value = Number(input.value);
    return Number.isFinite(value) && value > 0 ? Math.floor(value) : 0;
  }

  function personDamagesActive() {
    var yes = document.querySelector('input[name="personDamagesEnabled"][value="true"]');
    if (yes && yes.checked) {
      return true;
    }
    return CATEGORIES.some(function (category) {
      return readCount(category.countId) > 0;
    });
  }

  function ensurePersonDamagesEnabled() {
    if (!personDamagesActive()) {
      return;
    }
    var yes = document.querySelector('input[name="personDamagesEnabled"][value="true"]');
    if (yes && !yes.checked && !yes.disabled) {
      yes.checked = true;
    }
  }

  function collectState(current) {
    var persons = current && Array.isArray(current.persons) ? current.persons.map(normalizeEntry) : [];
    if (!wrap) {
      return { persons: persons };
    }
    var rows = wrap.querySelectorAll('[data-person-damage-index]');
    if (!rows.length) {
      return { persons: persons };
    }
    var next = [];
    rows.forEach(function (row) {
      var idx = Number(row.dataset.personDamageIndex);
      if (!Number.isFinite(idx) || idx < 0) {
        return;
      }
      var nameInput = row.querySelector('[data-field="name"]');
      var addressInput = row.querySelector('[data-field="address"]');
      var birthdateInput = row.querySelector('[data-field="birthdate"]');
      var birthdate = birthdateInput && birthdateInput.value ? birthdateInput.value : '';
      next[idx] = {
        name: nameInput ? nameInput.value.trim() : '',
        address: addressInput ? addressInput.value.trim() : '',
        birthdate: birthdate
      };
    });
    return { persons: next.map(normalizeEntry) };
  }

  function syncHidden(state) {
    var hidden = document.getElementById('personDamageDetailsJson');
    if (!hidden) {
      return;
    }
    var payload = state || emptyDetails();
    if (!personDamagesActive()) {
      payload = emptyDetails();
    }
    hidden.value = JSON.stringify(payload);
  }

  function parsePerpetratorInitial(raw) {
    if (!raw) {
      return emptyPerpetrator();
    }
    try {
      var parsed = JSON.parse(raw);
      return {
        name: parsed && parsed.name ? String(parsed.name) : '',
        address: parsed && parsed.address ? String(parsed.address) : '',
        birthdate: parsed && parsed.birthdate ? String(parsed.birthdate) : '',
        licensePlate: parsed && parsed.licensePlate ? String(parsed.licensePlate) : ''
      };
    } catch (e) {
      return emptyPerpetrator();
    }
  }

  function emptyPerpetrator() {
    return { name: '', address: '', birthdate: '', licensePlate: '' };
  }

  function collectPerpetratorState() {
    var wrapEl = document.getElementById('damage-perpetrator-wrap');
    if (!wrapEl) {
      return emptyPerpetrator();
    }
    var nameInput = wrapEl.querySelector('[data-field="name"]');
    var addressInput = wrapEl.querySelector('[data-field="address"]');
    var birthdateInput = wrapEl.querySelector('[data-field="birthdate"]');
    var licensePlateInput = wrapEl.querySelector('[data-field="licensePlate"]');
    return {
      name: nameInput ? nameInput.value.trim() : '',
      address: addressInput ? addressInput.value.trim() : '',
      birthdate: birthdateInput && birthdateInput.value ? birthdateInput.value : null,
      licensePlate: licensePlateInput ? licensePlateInput.value.trim() : ''
    };
  }

  function perpetratorPayload(entry) {
    var data = entry || emptyPerpetrator();
    return {
      name: data.name ? data.name : null,
      address: data.address ? data.address : null,
      birthdate: data.birthdate ? data.birthdate : null,
      licensePlate: data.licensePlate ? data.licensePlate : null
    };
  }

  function syncPerpetratorHidden(entry) {
    var hidden = document.getElementById('damagePerpetratorJson');
    if (!hidden) {
      return;
    }
    hidden.value = JSON.stringify(perpetratorPayload(entry || collectPerpetratorState()));
  }

  function renderPerpetrator() {
    var wrapEl = document.getElementById('damage-perpetrator-wrap');
    if (!wrapEl) {
      return;
    }
    var entry = perpetratorState;
    wrapEl.innerHTML =
      '<div class="incident-form-grid-4 damage-perpetrator-fields">' +
        '<div class="form-group">' +
          '<label>Name</label>' +
          '<input type="text" maxlength="255" data-field="name" ' +
            (perpetratorReadonly ? 'readonly ' : '') +
            'value="' + esc(entry.name || '') + '" placeholder="Vor- und Nachname"/>' +
        '</div>' +
        '<div class="form-group">' +
          '<label>Anschrift</label>' +
          '<input type="text" maxlength="512" data-field="address" ' +
            (perpetratorReadonly ? 'readonly ' : '') +
            'value="' + esc(entry.address || '') + '" placeholder="Straße, PLZ Ort"/>' +
        '</div>' +
        '<div class="form-group">' +
          '<label>Geburtsdatum</label>' +
          '<input type="date" data-field="birthdate" ' +
            (perpetratorReadonly ? 'readonly ' : '') +
            'value="' + esc(entry.birthdate || '') + '"/>' +
        '</div>' +
        '<div class="form-group">' +
          '<label>Kennzeichen</label>' +
          '<input type="text" maxlength="32" data-field="licensePlate" ' +
            (perpetratorReadonly ? 'readonly ' : '') +
            'value="' + esc(entry.licensePlate || '') + '" placeholder="z. B. AB-C 1234"/>' +
        '</div>' +
      '</div>';
    if (!perpetratorReadonly) {
      wrapEl.querySelectorAll('input').forEach(function (input) {
        input.addEventListener('input', onPerpetratorFieldChange);
        input.addEventListener('change', onPerpetratorFieldChange);
      });
    }
    syncPerpetratorHidden();
  }

  function onPerpetratorFieldChange() {
    perpetratorState = collectPerpetratorState();
    syncPerpetratorHidden();
  }

  function initPerpetratorHiddenFromInitial() {
    var hidden = document.getElementById('damagePerpetratorJson');
    if (!hidden || hidden.value) {
      return;
    }
    var initial = readPerpetratorInitialPayload();
    if (initial) {
      hidden.value = initial;
    }
  }

  function readPerpetratorInitialPayload() {
    var hidden = document.getElementById('damagePerpetratorJson');
    if (hidden && hidden.value) {
      return hidden.value;
    }
    var wrapEl = document.getElementById('damage-perpetrator-wrap');
    if (wrapEl && wrapEl.dataset.initial) {
      return wrapEl.dataset.initial;
    }
    return '{}';
  }

  var perpetratorState = emptyPerpetrator();
  var perpetratorReadonly = false;

  var MANGEL_AN_TYPES = [
    { key: 'GEBAEUDE', label: 'Gebäude' },
    { key: 'FAHRZEUG', label: 'Fahrzeug' },
    { key: 'GERAET', label: 'Gerät' },
    { key: 'PSA', label: 'PSA' }
  ];

  function emptyMaterialEntry() {
    return {
      mangelAn: 'GEBAEUDE',
      bezeichnung: '',
      vehicleId: null,
      mangelBeschreibung: '',
      ursache: '',
      verbleib: ''
    };
  }

  function parseMaterialInitial(raw) {
    if (!raw) {
      return [];
    }
    try {
      var parsed = JSON.parse(raw);
      if (!Array.isArray(parsed)) {
        return [];
      }
      return parsed.map(function (item) {
        return {
          mangelAn: item && item.mangelAn ? String(item.mangelAn) : 'GEBAEUDE',
          bezeichnung: item && item.bezeichnung ? String(item.bezeichnung) : '',
          vehicleId: item && item.vehicleId ? Number(item.vehicleId) : null,
          mangelBeschreibung: item && item.mangelBeschreibung ? String(item.mangelBeschreibung) : '',
          ursache: item && item.ursache ? String(item.ursache) : '',
          verbleib: item && item.verbleib ? String(item.verbleib) : ''
        };
      });
    } catch (e) {
      return [];
    }
  }

  function parseVehicles(raw) {
    if (!raw) {
      return [];
    }
    try {
      var parsed = JSON.parse(raw);
      return Array.isArray(parsed) ? parsed : [];
    } catch (e) {
      return [];
    }
  }

  function materialEntryHasContent(entry) {
    if (!entry) {
      return false;
    }
    return Boolean(
      (entry.bezeichnung && entry.bezeichnung.trim())
        || (entry.mangelBeschreibung && entry.mangelBeschreibung.trim())
        || (entry.ursache && entry.ursache.trim())
        || (entry.verbleib && entry.verbleib.trim())
        || (entry.vehicleId && Number(entry.vehicleId) > 0)
    );
  }

  function normalizeMaterialPayload(entries) {
    return (entries || [])
      .map(function (entry) {
        var vehicleId = entry.vehicleId && Number(entry.vehicleId) > 0 ? Number(entry.vehicleId) : null;
        return {
          mangelAn: entry.mangelAn || 'GEBAEUDE',
          bezeichnung: entry.bezeichnung ? entry.bezeichnung.trim() : null,
          vehicleId: vehicleId,
          mangelBeschreibung: entry.mangelBeschreibung ? entry.mangelBeschreibung.trim() : null,
          ursache: entry.ursache ? entry.ursache.trim() : null,
          verbleib: entry.verbleib ? entry.verbleib.trim() : null
        };
      })
      .filter(materialEntryHasContent);
  }

  function collectMaterialState() {
    var wrapEl = document.getElementById('material-damage-wrap');
    if (!wrapEl) {
      return [];
    }
    var entries = [];
    wrapEl.querySelectorAll('[data-material-damage-index]').forEach(function (row) {
      var typeSelect = row.querySelector('[data-field="mangelAn"]');
      var bezeichnungInput = row.querySelector('[data-field="bezeichnung"]');
      var vehicleSelect = row.querySelector('[data-field="vehicleId"]');
      var beschreibungInput = row.querySelector('[data-field="mangelBeschreibung"]');
      var ursacheInput = row.querySelector('[data-field="ursache"]');
      var verbleibInput = row.querySelector('[data-field="verbleib"]');
      var vehicleValue = vehicleSelect && vehicleSelect.value ? Number(vehicleSelect.value) : null;
      entries.push({
        mangelAn: typeSelect ? typeSelect.value : 'GEBAEUDE',
        bezeichnung: bezeichnungInput ? bezeichnungInput.value.trim() : '',
        vehicleId: Number.isFinite(vehicleValue) && vehicleValue > 0 ? vehicleValue : null,
        mangelBeschreibung: beschreibungInput ? beschreibungInput.value.trim() : '',
        ursache: ursacheInput ? ursacheInput.value.trim() : '',
        verbleib: verbleibInput ? verbleibInput.value.trim() : ''
      });
    });
    return entries;
  }

  function syncMaterialHidden(entries) {
    var hidden = document.getElementById('materialDamageEntriesJson');
    if (!hidden) {
      return;
    }
    hidden.value = JSON.stringify(normalizeMaterialPayload(entries || collectMaterialState()));
  }

  function mangelAnLabel(key) {
    var found = MANGEL_AN_TYPES.find(function (item) {
      return item.key === key;
    });
    return found ? found.label : key;
  }

  function vehicleLabel(vehicles, vehicleId) {
    if (!vehicleId) {
      return '—';
    }
    var found = vehicles.find(function (vehicle) {
      return Number(vehicle.id) === Number(vehicleId);
    });
    return found ? found.name : 'Fahrzeug #' + vehicleId;
  }

  function buildMangelAnOptions(selected) {
    return MANGEL_AN_TYPES.map(function (item) {
      return '<option value="' + esc(item.key) + '"' + (item.key === selected ? ' selected' : '') + '>'
        + esc(item.label) + '</option>';
    }).join('');
  }

  function buildVehicleOptions(vehicles, selectedId) {
    var html = '<option value="">— kein Fahrzeug / nicht zutreffend —</option>';
    vehicles.forEach(function (vehicle) {
      var id = Number(vehicle.id);
      html += '<option value="' + esc(String(id)) + '"' + (id === Number(selectedId) ? ' selected' : '') + '>'
        + esc(vehicle.name || ('Fahrzeug #' + id)) + '</option>';
    });
    return html;
  }

  var materialDamageState = [];
  var materialDamageReadonly = false;
  var materialDamageVehicles = [];

  function renderMaterialEntry(index, entry, readonly) {
    var row = document.createElement('div');
    row.className = 'material-damage-entry';
    row.dataset.materialDamageIndex = String(index);
    if (readonly) {
      row.innerHTML =
        '<div class="material-damage-entry__title">Mangel ' + (index + 1) + '</div>' +
        '<dl class="material-damage-entry__readonly">' +
          '<div><dt>Art</dt><dd>' + esc(mangelAnLabel(entry.mangelAn)) + '</dd></div>' +
          '<div><dt>Bezeichnung</dt><dd>' + esc(entry.bezeichnung || '—') + '</dd></div>' +
          '<div><dt>Fahrzeug</dt><dd>' + esc(vehicleLabel(materialDamageVehicles, entry.vehicleId)) + '</dd></div>' +
          '<div class="material-damage-entry__readonly--full"><dt>Beschreibung</dt><dd>'
            + esc(entry.mangelBeschreibung || '—') + '</dd></div>' +
          '<div><dt>Ursache</dt><dd>' + esc(entry.ursache || '—') + '</dd></div>' +
          '<div><dt>Verbleib</dt><dd>' + esc(entry.verbleib || '—') + '</dd></div>' +
        '</dl>';
      return row;
    }
    row.innerHTML =
      '<div class="material-damage-entry__header">' +
        '<div class="material-damage-entry__title">Mangel ' + (index + 1) + '</div>' +
        '<button type="button" class="btn btn--outline btn--sm material-damage-entry__remove" ' +
          'data-action="remove-material-damage">Entfernen</button>' +
      '</div>' +
      '<div class="incident-form-grid-2 material-damage-entry__fields">' +
        '<div class="form-group">' +
          '<label>Art</label>' +
          '<select data-field="mangelAn" class="field">' + buildMangelAnOptions(entry.mangelAn || 'GEBAEUDE') + '</select>' +
        '</div>' +
        '<div class="form-group">' +
          '<label>Bezeichnung, ggf. Gerätenummer</label>' +
          '<input type="text" maxlength="255" data-field="bezeichnung" class="field" ' +
            'value="' + esc(entry.bezeichnung || '') + '" placeholder="z. B. TLF 16/25, Gerätenummer 123"/>' +
        '</div>' +
        '<div class="form-group form-group--full">' +
          '<label>Fahrzeug (auf dem sich das Gerät befindet)</label>' +
          '<select data-field="vehicleId" class="field">' +
            buildVehicleOptions(materialDamageVehicles, entry.vehicleId) +
          '</select>' +
          '<p class="hint text-sm">Wichtig, da Geräte auf mehreren Fahrzeugen existieren können.</p>' +
        '</div>' +
        '<div class="form-group form-group--full">' +
          '<label>Schaden Beschreibung</label>' +
          '<textarea data-field="mangelBeschreibung" class="field" rows="3" ' +
            'placeholder="Beschreibung des Schadens">' + esc(entry.mangelBeschreibung || '') + '</textarea>' +
        '</div>' +
        '<div class="form-group">' +
          '<label>Ursache</label>' +
          '<input type="text" data-field="ursache" class="field" ' +
            'value="' + esc(entry.ursache || '') + '" placeholder="Vermutete oder festgestellte Ursache"/>' +
        '</div>' +
        '<div class="form-group">' +
          '<label>Verbleib</label>' +
          '<input type="text" data-field="verbleib" class="field" ' +
            'value="' + esc(entry.verbleib || '') + '" placeholder="Verbleib"/>' +
        '</div>' +
      '</div>';
    row.querySelector('[data-action="remove-material-damage"]')?.addEventListener('click', function () {
      var damageWrap = document.getElementById('material-damage-wrap');
      if (damageWrap && damageWrap.querySelector('[data-material-damage-index]')) {
        materialDamageState = collectMaterialState();
      }
      materialDamageState.splice(index, 1);
      renderMaterialDamages();
    });
    row.querySelectorAll('input, select, textarea').forEach(function (input) {
      input.addEventListener('input', onMaterialFieldChange);
      input.addEventListener('change', onMaterialFieldChange);
    });
    return row;
  }

  function onMaterialFieldChange() {
    materialDamageState = collectMaterialState();
    syncMaterialHidden(materialDamageState);
  }

  function renderMaterialDamages() {
    var wrapEl = document.getElementById('material-damage-wrap');
    if (!wrapEl) {
      return;
    }
    wrapEl.innerHTML = '';
    var entries = materialDamageState.length ? materialDamageState : (materialDamageReadonly ? [] : []);
    if (!entries.length && materialDamageReadonly) {
      wrapEl.innerHTML = '<p class="hint material-damage-details-hint">Keine Mängel erfasst.</p>';
      return;
    }
    var list = document.createElement('div');
    list.className = 'material-damage-list';
    entries.forEach(function (entry, index) {
      list.appendChild(renderMaterialEntry(index, entry, materialDamageReadonly));
    });
    wrapEl.appendChild(list);
    if (!materialDamageReadonly) {
      var actions = document.createElement('div');
      actions.className = 'material-damage-actions';
      actions.innerHTML =
        '<button type="button" class="btn btn--primary btn--sm material-damage-actions__add" ' +
          'data-action="add-material-damage">+ Mangel hinzufügen</button>';
      actions.querySelector('[data-action="add-material-damage"]')?.addEventListener('click', function () {
        if (wrapEl.querySelector('[data-material-damage-index]')) {
          materialDamageState = collectMaterialState();
        }
        materialDamageState.push(emptyMaterialEntry());
        renderMaterialDamages();
      });
      wrapEl.appendChild(actions);
    }
    syncMaterialHidden(entries);
  }

  function readMaterialInitialPayload() {
    var hidden = document.getElementById('materialDamageEntriesJson');
    if (hidden && hidden.value) {
      return hidden.value;
    }
    var wrapEl = document.getElementById('material-damage-wrap');
    if (wrapEl && wrapEl.dataset.initial) {
      return wrapEl.dataset.initial;
    }
    return '[]';
  }

  function initMaterialHiddenFromInitial() {
    var hidden = document.getElementById('materialDamageEntriesJson');
    if (!hidden || hidden.value) {
      return;
    }
    var initial = readMaterialInitialPayload();
    if (initial) {
      hidden.value = initial;
    }
  }

  function initMaterialDamages(scope) {
    var wrapEl = scope.querySelector
        ? scope.querySelector('#material-damage-wrap')
        : document.getElementById('material-damage-wrap');
    if (!wrapEl) {
      return;
    }
    materialDamageReadonly = wrapEl.dataset.readonly === 'true';
    materialDamageVehicles = parseVehicles(wrapEl.dataset.vehicles || '[]');
    if (wrapEl.querySelector('[data-material-damage-index]') && !materialDamageReadonly) {
      materialDamageState = collectMaterialState();
      syncMaterialHidden(materialDamageState);
      return;
    }
    initMaterialHiddenFromInitial();
    materialDamageState = parseMaterialInitial(readMaterialInitialPayload());
    renderMaterialDamages();
  }

  function syncBeforeSave() {
    ensurePersonDamagesEnabled();
    state = collectState(state);
    if (personDamagesActive()) {
      state.persons = fitPersons(state.persons, maxPersonCount(), true);
    }
    syncHidden(state);
    perpetratorState = collectPerpetratorState();
    syncPerpetratorHidden();
    materialDamageState = collectMaterialState();
    syncMaterialHidden(materialDamageState);
  }

  function renderEntry(index, entry, readonly, minCount) {
    var row = document.createElement('div');
    row.className = 'person-damage-entry';
    row.dataset.personDamageIndex = String(index);
    var canRemove = !readonly && index >= minCount;
    row.innerHTML =
      '<div class="person-damage-entry__header">' +
        '<div class="person-damage-entry__title">Person ' + (index + 1) + '</div>' +
        (canRemove
          ? '<button type="button" class="btn btn--outline btn--sm" data-action="remove-person-damage">Entfernen</button>'
          : '') +
      '</div>' +
      '<div class="incident-form-grid-3 person-damage-entry__fields">' +
        '<div class="form-group">' +
          '<label>Name</label>' +
          '<input type="text" maxlength="255" data-field="name" ' +
            (readonly ? 'readonly ' : '') +
            'value="' + esc(entry.name || '') + '" placeholder="Vor- und Nachname"/>' +
        '</div>' +
        '<div class="form-group">' +
          '<label>Adresse</label>' +
          '<input type="text" maxlength="512" data-field="address" ' +
            (readonly ? 'readonly ' : '') +
            'value="' + esc(entry.address || '') + '" placeholder="Straße, PLZ Ort"/>' +
        '</div>' +
        '<div class="form-group">' +
          '<label>Geburtsdatum</label>' +
          '<input type="date" data-field="birthdate" ' +
            (readonly ? 'readonly ' : '') +
            'value="' + esc(entry.birthdate || '') + '"/>' +
        '</div>' +
      '</div>';
    if (!readonly) {
      row.querySelectorAll('input').forEach(function (input) {
        input.addEventListener('input', onFieldChange);
        input.addEventListener('change', onFieldChange);
      });
      var removeBtn = row.querySelector('[data-action="remove-person-damage"]');
      if (removeBtn) {
        removeBtn.addEventListener('click', function () {
          state = collectState(state);
          if (index >= 0 && index < state.persons.length) {
            state.persons.splice(index, 1);
          }
          state.persons = fitPersons(state.persons, maxPersonCount(), true);
          render({ skipCollect: true, keepEmptyExtras: false });
        });
      }
    }
    return row;
  }

  var state = emptyDetails();
  var wrap = null;
  var readonly = false;

  function onFieldChange() {
    state = collectState(state);
    syncHidden(state);
  }

  function render(options) {
    if (!wrap) {
      return;
    }
    if (!options || options.skipCollect !== true) {
      state = collectState(state);
    }
    wrap.innerHTML = '';
    if (!personDamagesActive()) {
      syncHidden(emptyDetails());
      return;
    }
    var minCount = maxPersonCount();
    var keepEmptyExtras = Boolean(options && options.keepEmptyExtras);
    state.persons = fitPersons(state.persons, minCount, !keepEmptyExtras);
    if (!state.persons.length) {
      wrap.innerHTML = '<p class="hint person-damage-details-hint">Tragen Sie bei den Personenschäden eine Anzahl ein, um die Detailfelder anzuzeigen.</p>';
      syncHidden(state);
      return;
    }
    var section = document.createElement('div');
    section.className = 'person-damage-category';
    var title = document.createElement('h5');
    title.className = 'person-damage-category__title';
    title.textContent = 'Betroffene Personen (' + state.persons.length + ')';
    section.appendChild(title);
    if (!readonly) {
      var hint = document.createElement('p');
      hint.className = 'hint person-damage-details-hint';
      hint.textContent = 'Eine gerettete Person kann zugleich verletzt sein. Mit + erfassen Sie weitere Personen.';
      section.appendChild(hint);
    }
    state.persons.forEach(function (entry, index) {
      section.appendChild(renderEntry(index, entry, readonly, minCount));
    });
    wrap.appendChild(section);
    if (!readonly) {
      var actions = document.createElement('div');
      actions.className = 'person-damage-actions';
      actions.innerHTML =
        '<button type="button" class="btn btn--primary btn--sm person-damage-actions__add" ' +
          'data-action="add-person-damage">+ Person hinzufügen</button>';
      actions.querySelector('[data-action="add-person-damage"]')?.addEventListener('click', function () {
        state = collectState(state);
        state.persons = fitPersons(state.persons, maxPersonCount(), false);
        state.persons.push(emptyEntry());
        render({ skipCollect: true, keepEmptyExtras: true });
      });
      wrap.appendChild(actions);
    }
    syncHidden(state);
  }

  function bindCountInputs(scope) {
    CATEGORIES.forEach(function (category) {
      var input = scope.getElementById ? scope.getElementById(category.countId) : document.getElementById(category.countId);
      if (!input || input.dataset.personDamageBound === 'true') {
        return;
      }
      input.dataset.personDamageBound = 'true';
      input.addEventListener('input', render);
      input.addEventListener('change', render);
    });
    scope.querySelectorAll('input[name="personDamagesEnabled"]').forEach(function (radio) {
      if (radio.dataset.personDamageBound === 'true') {
        return;
      }
      radio.dataset.personDamageBound = 'true';
      radio.addEventListener('change', render);
    });
    bindSaveSync(scope);
  }

  function bindSaveSync(scope) {
    var form = document.getElementById('einsatzbericht-form');
    if (form && form.dataset.personDamageSubmitBound !== 'true') {
      form.dataset.personDamageSubmitBound = 'true';
      form.addEventListener('submit', syncBeforeSave, true);
    }
    (scope.querySelectorAll
        ? scope.querySelectorAll('button[form="einsatzbericht-form"][type="submit"]')
        : document.querySelectorAll('button[form="einsatzbericht-form"][type="submit"]'))
      .forEach(function (btn) {
        if (btn.dataset.personDamageSubmitBound === 'true') {
          return;
        }
        btn.dataset.personDamageSubmitBound = 'true';
        btn.addEventListener('click', syncBeforeSave);
      });
  }

  function readInitialPayload() {
    var hidden = document.getElementById('personDamageDetailsJson');
    if (hidden && hidden.value) {
      return hidden.value;
    }
    var wrapEl = document.getElementById('person-damage-details-wrap');
    if (wrapEl && wrapEl.dataset.initial) {
      return wrapEl.dataset.initial;
    }
    return '{}';
  }

  function initHiddenFromInitial() {
    var hidden = document.getElementById('personDamageDetailsJson');
    if (!hidden || hidden.value) {
      return;
    }
    var initial = readInitialPayload();
    if (initial) {
      hidden.value = initial;
    }
  }

  function initPerpetrator(root) {
    var scope = root || document;
    var wrapEl = scope.querySelector
        ? scope.querySelector('#damage-perpetrator-wrap')
        : document.getElementById('damage-perpetrator-wrap');
    if (!wrapEl) {
      return;
    }
    perpetratorReadonly = wrapEl.dataset.readonly === 'true';
    if (wrapEl.querySelector('[data-field="name"]') && !perpetratorReadonly) {
      perpetratorState = collectPerpetratorState();
      syncPerpetratorHidden(perpetratorState);
      return;
    }
    initPerpetratorHiddenFromInitial();
    perpetratorState = parsePerpetratorInitial(readPerpetratorInitialPayload());
    renderPerpetrator();
  }

  function initPersonDamage(scope) {
    wrap = scope.querySelector
        ? scope.querySelector('#person-damage-details-wrap')
        : document.getElementById('person-damage-details-wrap');
    if (!wrap) {
      return;
    }
    readonly = wrap.dataset.readonly === 'true';
    if (wrap.querySelector('[data-person-damage-index]') && !readonly) {
      state = collectState(state);
      syncHidden(state);
      return;
    }
    initHiddenFromInitial();
    state = parseInitial(readInitialPayload());
    bindCountInputs(scope);
    render();
  }

  function init(root) {
    var scope = root || document;
    bindSaveSync(scope);
    initPersonDamage(scope);
    initPerpetrator(scope);
    initMaterialDamages(scope);
  }

  window.BerichteSchaeden = { init: init, syncBeforeSave: syncBeforeSave };
})();
