(function () {
  function closeModal(overlay) {
    if (!overlay) return;
    overlay.classList.remove('active');
    if (!document.querySelector('.modal-overlay.active')) {
      document.body.classList.remove('modal-open');
    }
  }

  function openModal(id) {
    const overlay = document.getElementById(id);
    if (!overlay) return;
    overlay.classList.add('active');
    document.body.classList.add('modal-open');
    const focusable = overlay.querySelector(
      'input:not([type="hidden"]):not([disabled]), select, textarea, button[data-close-modal]');
    if (focusable && focusable.type !== 'button') {
      focusable.focus();
    }
  }

  function syncUnitRequirement(scopeRoot) {
    const roleSelect = scopeRoot.querySelector('[data-unit-role-select]');
    const unitField = scopeRoot.querySelector('[data-unit-field]');
    if (!roleSelect || !unitField) return;

    const role = roleSelect.value;
    const isSuperAdmin = role === 'SUPER_ADMIN';
    const unitSelect = unitField.querySelector('[data-unit-select]');
    const hintSuper = unitField.querySelector('[data-unit-hint-super]');
    const hintRequired = unitField.querySelector('[data-unit-hint-required]');

    if (unitSelect) {
      unitSelect.required = !isSuperAdmin;
      if (isSuperAdmin) {
        unitSelect.setCustomValidity('');
      }
    }
    if (hintSuper) hintSuper.hidden = !isSuperAdmin;
    if (hintRequired) hintRequired.hidden = isSuperAdmin;
  }

  function syncResetPasswordFields() {
    const form = document.getElementById('form-reset-pw');
    const manualField = document.getElementById('reset-pw-manual-field');
    const pw = document.getElementById('reset-pw-value');
    if (!form) return;
    const checked = form.querySelector('input[name="passwordDelivery"]:checked');
    const mode = checked ? checked.value : 'manual';
    const showManual = mode === 'manual';
    if (manualField) manualField.hidden = !showManual;
    if (pw) {
      pw.required = showManual;
      if (!showManual) pw.value = '';
    }
  }

  function initResetPasswordHandlers() {
    const form = document.getElementById('form-reset-pw');
    if (!form) return;
    form.querySelectorAll('input[name="passwordDelivery"]').forEach((radio) => {
      radio.addEventListener('change', syncResetPasswordFields);
    });
    form.addEventListener('submit', (e) => {
      const checked = form.querySelector('input[name="passwordDelivery"]:checked');
      const mode = checked ? checked.value : 'manual';
      if (mode !== 'manual') return;
      const pw = document.getElementById('reset-pw-value');
      const minLen = pw ? parseInt(pw.getAttribute('minlength') || '8', 10) : 8;
      const value = pw ? pw.value : '';
      if (!value || value.length < minLen) {
        e.preventDefault();
        if (pw) pw.focus();
        window.alert('Bitte ein Passwort mit mindestens ' + minLen + ' Zeichen eingeben.');
      }
    });
    syncResetPasswordFields();
  }

  function initUnitRoleHandlers() {
    document.querySelectorAll('[data-unit-role-select]').forEach((select) => {
      const root = select.closest('form') || select.closest('.modal');
      if (!root) return;
      select.addEventListener('change', () => syncUnitRequirement(root));
      syncUnitRequirement(root);
    });
  }

  document.querySelectorAll('[data-open-modal]').forEach((btn) => {
    btn.addEventListener('click', (e) => {
      e.preventDefault();
      const modalId = btn.getAttribute('data-open-modal');
      openModal(modalId);

      if (modalId === 'modal-reset-pw') {
        const form = document.getElementById('form-reset-pw');
        const label = document.getElementById('reset-pw-username');
        const emailHint = document.getElementById('reset-pw-email');
        if (form && btn.dataset.resetUrl) {
          form.action = btn.dataset.resetUrl;
        }
        if (label && btn.dataset.username) {
          label.textContent = 'Benutzer: ' + btn.dataset.username;
        }
        if (emailHint) {
          const mail = btn.dataset.loginEmail;
          emailHint.textContent =
            mail && mail.trim() ? 'E-Mail: ' + mail : 'Keine E-Mail hinterlegt — Versand nicht möglich.';
        }
        const emailRadio = form && form.querySelector('input[name="passwordDelivery"][value="email"]');
        const manualRadio = form && form.querySelector('input[name="passwordDelivery"][value="manual"]');
        if (emailRadio && emailHint && emailHint.textContent.indexOf('Keine E-Mail') === -1) {
          emailRadio.checked = true;
        } else if (manualRadio) {
          manualRadio.checked = true;
        }
        syncResetPasswordFields();
      }

      if (modalId === 'modal-edit-unit') {
        const form = document.getElementById('form-edit-unit');
        if (!form) return;
        const idInput = form.querySelector('[name="unitId"]');
        const nameInput = form.querySelector('[name="name"]');
        const activeInput = form.querySelector('[name="active"]');
        if (idInput) idInput.value = btn.dataset.unitId || '';
        if (nameInput) nameInput.value = btn.dataset.unitName || '';
        if (activeInput) activeInput.checked = btn.dataset.unitActive === 'true';
        const title = document.getElementById('edit-unit-title');
        if (title && btn.dataset.unitName) {
          title.textContent = btn.dataset.unitName;
        }
      }

      if (modalId === 'modal-edit-user') {
        const userId = btn.dataset.userId;
        const form = document.getElementById('form-edit-user');
        const rfidForm = document.getElementById('form-edit-rfid');
        const title = document.getElementById('edit-user-title');
        if (form && userId) {
          form.action = form.action.replace(/\/users\/\d+/, '/users/' + userId);
          if (!form.action.includes('/users/' + userId)) {
            form.action = '/admin/users/' + userId;
          }
        }
        if (rfidForm && userId) {
          rfidForm.action = '/admin/users/' + userId + '/rfid';
        }
        if (title) title.textContent = btn.dataset.username || '—';
        const setVal = (id, val) => {
          const el = document.getElementById(id);
          if (el) el.value = val != null ? val : '';
        };
        setVal('editUsername', btn.dataset.username);
        setVal('editDisplayName', btn.dataset.displayName);
        setVal('editLoginEmail', btn.dataset.loginEmail || '');
        const roleEl = document.getElementById('editRole');
        if (roleEl && btn.dataset.role) roleEl.value = btn.dataset.role;
        const orgRoleEl = document.getElementById('editOrgRole');
        if (orgRoleEl && btn.dataset.orgRoleId) orgRoleEl.value = btn.dataset.orgRoleId;
        const unitEl = document.getElementById('editUnitIdForm');
        if (unitEl) unitEl.value = btn.dataset.unitId || '';
        const activeEl = document.getElementById('editActive');
        if (activeEl) activeEl.checked = btn.dataset.active === 'true';
        const rfidList = document.getElementById('edit-user-rfid-list');
        const src = document.getElementById('edit-user-rfid-src-' + userId);
        if (rfidList && src) {
          rfidList.innerHTML = src.innerHTML;
        }
        const rfidSection = document.getElementById('edit-user-rfid-section');
        if (rfidSection) {
          rfidSection.hidden = btn.dataset.vehicleAccount === 'true';
        }
        syncUnitRequirement(document.getElementById('modal-edit-user') || form);
      }

      if (modalId === 'modal-vehicle-pw') {
        const form = document.getElementById('form-vehicle-pw');
        const label = document.getElementById('vehicle-pw-username');
        if (form && btn.dataset.userId) {
          form.action = '/admin/users/' + btn.dataset.userId + '/vehicle-password';
        }
        if (label) {
          label.textContent = 'Benutzer: ' + (btn.dataset.username || '—');
        }
        const generateRadio = form && form.querySelector('input[name="passwordDelivery"][value="generate"]');
        if (generateRadio) generateRadio.checked = true;
        const manualField = document.getElementById('vehicle-pw-manual-field');
        const manualInput = document.getElementById('vehicle-pw-value');
        if (manualField) manualField.hidden = true;
        if (manualInput) {
          manualInput.value = '';
          manualInput.required = false;
        }
      }

      if (modalId === 'modal-new-user') {
        const form = document.getElementById('form-new-user');
        if (form) {
          const roleEl = document.getElementById('adminRole');
          const defaultRole = form.getAttribute('data-default-role') || 'USER';
          if (roleEl) roleEl.value = defaultRole;
          const defaultUnitId = form.getAttribute('data-default-unit-id');
          const unitGlobal = document.getElementById('adminUnitIdForm');
          const unitEinheit = document.getElementById('adminUnitIdFormEinheit');
          if (defaultUnitId) {
            if (unitGlobal) unitGlobal.value = defaultUnitId;
            if (unitEinheit) unitEinheit.value = defaultUnitId;
          }
          syncUnitRequirement(form);
        }
      }
    });
  });

  document.querySelectorAll('[data-close-modal]').forEach((btn) => {
    btn.addEventListener('click', () => closeModal(btn.closest('.modal-overlay')));
  });

  initUnitRoleHandlers();
  initResetPasswordHandlers();

  function initTestModeToggle() {
    const form = document.getElementById('testmode-toggle-form');
    const checkbox = document.getElementById('testmode-toggle-checkbox');
    const hidden = document.getElementById('testmode-enabled-param');
    if (!form || !checkbox || !hidden) return;

    checkbox.addEventListener('change', () => {
      hidden.value = checkbox.checked ? 'true' : 'false';
      if (typeof form.requestSubmit === 'function') {
        form.requestSubmit();
      } else {
        setTimeout(() => form.submit(), 0);
      }
    });
  }

  initTestModeToggle();
})();
