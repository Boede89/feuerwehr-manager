(function () {
  'use strict';

  var root = document.getElementById('login-rfid');
  if (!root) {
    return;
  }

  var DEFAULT_BAUD = Number(root.dataset.serialBaud || 9600);
  var statusEl = document.getElementById('login-rfid-status');
  var connectBtn = document.getElementById('login-rfid-connect');
  var unknownModal = document.getElementById('modal-rfid-register-unknown');
  var unknownForm = document.getElementById('form-rfid-register-unknown');
  var unknownChipEl = document.getElementById('unknown-rfid-chip');
  var unknownErrorEl = document.getElementById('unknown-rfid-error');
  var unknownCloseBtn = document.getElementById('modal-rfid-register-close');
  var unknownCancelBtn = document.getElementById('modal-rfid-register-cancel');
  var busy = false;
  var lastHandledUid = '';
  var lastHandledAt = 0;
  var serialPort = null;
  var usbSession = null;
  var readLoopActive = false;
  var usbFallbackArmed = false;
  var pendingUnknownChipUid = '';

  function getCsrfToken() {
    var meta = document.querySelector('meta[name="csrf-token"]');
    if (meta && meta.getAttribute('content')) {
      return meta.getAttribute('content');
    }
    var match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
    return match ? decodeURIComponent(match[1]) : '';
  }

  function getCsrfHeader() {
    var meta = document.querySelector('meta[name="csrf-header"]');
    return meta && meta.getAttribute('content') ? meta.getAttribute('content') : 'X-XSRF-TOKEN';
  }

  function setStatus(text, kind) {
    if (!statusEl) {
      return;
    }
    statusEl.textContent = text;
    statusEl.className = 'login-rfid__status' + (kind ? ' login-rfid__status--' + kind : '');
    statusEl.hidden = !text;
  }

  function showConnectButton(show) {
    if (connectBtn) {
      connectBtn.hidden = !show;
    }
  }

  function normalizeUid(raw) {
    var cleaned = String(raw).trim().replace(/[\s:\-]/g, '').toUpperCase();
    if (/^[0-9A-F]{4,128}$/.test(cleaned)) {
      return cleaned;
    }
    var match = cleaned.match(/[0-9A-F]{4,128}/);
    return match ? match[0] : null;
  }

  function shouldHandle(uid) {
    if (!uid) {
      return false;
    }
    var now = Date.now();
    return !(uid === lastHandledUid && now - lastHandledAt < 8000);
  }

  function markHandled(uid) {
    lastHandledUid = uid;
    lastHandledAt = Date.now();
  }

  function openUnknownChipModal(cardUid) {
    pendingUnknownChipUid = cardUid;
    if (unknownChipEl) {
      unknownChipEl.textContent = 'Chip: ' + cardUid;
    }
    if (unknownErrorEl) {
      unknownErrorEl.hidden = true;
      unknownErrorEl.textContent = '';
    }
    if (unknownModal) {
      unknownModal.classList.add('active');
      document.body.classList.add('modal-open');
    }
  }

  function closeUnknownChipModal() {
    if (unknownModal) {
      unknownModal.classList.remove('active');
      document.body.classList.remove('modal-open');
    }
  }

  function showUnknownError(message) {
    if (!unknownErrorEl) {
      return;
    }
    if (!message) {
      unknownErrorEl.hidden = true;
      unknownErrorEl.textContent = '';
      return;
    }
    unknownErrorEl.textContent = message;
    unknownErrorEl.hidden = false;
  }

  function loginWithUid(cardUid) {
    if (busy || !shouldHandle(cardUid)) {
      return;
    }
    busy = true;
    setStatus('Chip erkannt – Anmeldung …', 'busy');

    var headers = { 'Content-Type': 'application/json' };
    var csrf = getCsrfToken();
    if (csrf) {
      headers[getCsrfHeader()] = csrf;
    }

    fetch('/api/v1/auth/rfid', {
      method: 'POST',
      credentials: 'same-origin',
      headers: headers,
      body: JSON.stringify({ cardUid: cardUid })
    })
      .then(function (res) {
        return res.json().then(function (body) {
          return { ok: res.ok, body: body };
        });
      })
      .then(function (result) {
        if (!result.ok || !result.body || !result.body.success) {
          markHandled(cardUid);
          var code = result.body && result.body.errorCode;
          var msg = (result.body && result.body.message) || 'Anmeldung fehlgeschlagen';
          if (code === 'unknown_chip') {
            setStatus('', '');
            openUnknownChipModal(cardUid);
            busy = false;
            return;
          }
          setStatus(msg, 'error');
          if (typeof window.toast === 'function') {
            window.toast(msg, 'error');
          }
          busy = false;
          return;
        }
        markHandled(cardUid);
        if (result.body.totpRequired) {
          setStatus('Zweiter Faktor erforderlich …', 'ok');
        } else {
          setStatus('Erfolgreich – weiterleiten …', 'ok');
        }
        window.location.href = result.body.redirectUrl || '/';
      })
      .catch(function () {
        setStatus('Verbindung zum Server fehlgeschlagen', 'error');
        busy = false;
      });
  }

  function registerUnknownChipWithCredentials(username, password, cardUid) {
    var headers = { 'Content-Type': 'application/json' };
    var csrf = getCsrfToken();
    if (csrf) {
      headers[getCsrfHeader()] = csrf;
    }
    return fetch('/api/v1/auth/rfid/register-unknown', {
      method: 'POST',
      credentials: 'same-origin',
      headers: headers,
      body: JSON.stringify({
        cardUid: cardUid,
        username: username,
        password: password
      })
    }).then(function (res) {
      return res.json().then(function (body) {
        return { ok: res.ok, body: body };
      });
    });
  }

  function processChunk(buffer, chunk) {
    var combined = buffer + new TextDecoder().decode(chunk);
    var parts = combined.split(/\r\n|\n|\r/);
    var rest = parts.pop() || '';
    parts.forEach(function (line) {
      var uid = normalizeUid(line);
      if (uid) {
        loginWithUid(uid);
      }
    });
    return rest;
  }

  function usbApi() {
    return window.FwRfidUsb || null;
  }

  async function readSerialLoop() {
    if (!serialPort || !serialPort.readable || readLoopActive) {
      return;
    }
    readLoopActive = true;
    var buffer = '';
    try {
      while (serialPort.readable) {
        var reader = serialPort.readable.getReader();
        try {
          while (true) {
            var result = await reader.read();
            if (result.done) {
              break;
            }
            buffer = processChunk(buffer, result.value);
          }
        } finally {
          reader.releaseLock();
        }
      }
    } catch (err) {
      if (serialPort) {
        setStatus('Lesefehler', 'error');
        showConnectButton(true);
      }
    } finally {
      readLoopActive = false;
    }
  }

  async function readUsbLoop() {
    var usb = usbApi();
    if (!usb || !usbSession || readLoopActive) {
      return;
    }
    readLoopActive = true;
    var buffer = '';
    try {
      await usb.readLoop(usbSession, function (chunk) {
        buffer = processChunk(buffer, chunk);
      }, function () {
        return !!usbSession;
      });
    } catch (err) {
      if (usbSession) {
        var failed = usbSession;
        usbSession = null;
        if (usb) {
          await usb.close(failed);
        }
        setStatus('Lesefehler', 'error');
        showConnectButton(true);
        if (connectBtn) {
          connectBtn.disabled = false;
        }
      }
    } finally {
      readLoopActive = false;
    }
  }

  async function openPort(port) {
    if (!port) {
      return;
    }
    if (serialPort && serialPort !== port) {
      try {
        await serialPort.close();
      } catch (e) {
        /* ignore */
      }
    }
    serialPort = port;
    if (!serialPort.readable) {
      await serialPort.open({ baudRate: DEFAULT_BAUD });
    }
    setStatus('Chip auflegen', 'ok');
    showConnectButton(false);
    if (connectBtn) {
      connectBtn.disabled = true;
    }
    readSerialLoop();
  }

  async function openUsbDevice(device) {
    var usb = usbApi();
    if (!usb || !device) {
      return;
    }
    if (usbSession && usbSession.device !== device) {
      await usb.close(usbSession);
      usbSession = null;
    }
    usbSession = await usb.open(device, DEFAULT_BAUD);
    usbFallbackArmed = false;
    setStatus('Chip auflegen', 'ok');
    showConnectButton(false);
    if (connectBtn) {
      connectBtn.disabled = true;
    }
    readUsbLoop();
  }

  async function connectUsbReader() {
    var usb = usbApi();
    if (!usb || !usb.available()) {
      setStatus('RFID nicht verfügbar', 'error');
      showConnectButton(false);
      return;
    }
    try {
      setStatus('Verbinde …', 'busy');
      var device = await usb.requestDevice();
      await openUsbDevice(device);
    } catch (err) {
      var message = err && err.message ? err.message : '';
      if (/claim|zugriff|access|NetworkError/i.test(message)) {
        setStatus('USB-Zugriff auf den Leser fehlgeschlagen', 'error');
      } else {
        setStatus('RFID-Chip', 'warn');
      }
      showConnectButton(true);
      if (connectBtn) {
        connectBtn.disabled = false;
      }
    }
  }

  async function connectReader() {
    var usb = usbApi();
    if ((usb && usb.preferUsb()) || usbFallbackArmed) {
      await connectUsbReader();
      return;
    }
    if (!('serial' in navigator)) {
      if (usb && usb.available()) {
        await connectUsbReader();
        return;
      }
      setStatus('RFID nicht verfügbar', 'error');
      showConnectButton(false);
      return;
    }
    try {
      setStatus('Verbinde …', 'busy');
      var port = await navigator.serial.requestPort();
      await openPort(port);
    } catch (err) {
      if (usb && usb.canFallbackFromSerial()) {
        usbFallbackArmed = true;
        setStatus('Kein COM-Port. Nochmal tippen für USB-Zugriff.', 'warn');
      } else {
        setStatus('RFID-Chip', 'warn');
      }
      showConnectButton(true);
      if (connectBtn) {
        connectBtn.disabled = false;
      }
    }
  }

  async function tryAutoConnect() {
    var usb = usbApi();
    var hasSerial = 'serial' in navigator;
    var hasUsb = !!(usb && usb.available());
    if (!hasSerial && !hasUsb) {
      setStatus('RFID nicht verfügbar', 'error');
      showConnectButton(false);
      return;
    }
    if (!window.isSecureContext) {
      setStatus('HTTPS erforderlich', 'error');
      showConnectButton(false);
      return;
    }
    if (hasUsb && usb.preferUsb()) {
      try {
        var granted = await usb.getGrantedDevice();
        if (granted) {
          setStatus('Verbinde …', 'busy');
          await openUsbDevice(granted);
          return;
        }
      } catch (err) {
        /* USB-Freigabe fehlt noch – manuell verbinden */
      }
      setStatus('RFID-Chip', 'warn');
      showConnectButton(true);
      return;
    }
    if (hasSerial) {
      try {
        var ports = await navigator.serial.getPorts();
        if (ports.length > 0) {
          setStatus('Verbinde …', 'busy');
          await openPort(ports[0]);
          return;
        }
      } catch (err) {
        /* getPorts failed – manual connect */
      }
    }
    setStatus('RFID-Chip', 'warn');
    showConnectButton(true);
  }

  if (connectBtn) {
    connectBtn.addEventListener('click', connectReader);
  }

  if (unknownForm) {
    unknownForm.addEventListener('submit', function (e) {
      e.preventDefault();
      if (!pendingUnknownChipUid) {
        showUnknownError('Keine Chip-ID vorhanden.');
        return;
      }
      var usernameInput = document.getElementById('unknown-rfid-username');
      var passwordInput = document.getElementById('unknown-rfid-password');
      var username = usernameInput ? usernameInput.value.trim() : '';
      var password = passwordInput ? passwordInput.value : '';
      if (!username || !password) {
        showUnknownError('Bitte Benutzername und Passwort eingeben.');
        return;
      }
      showUnknownError('');
      registerUnknownChipWithCredentials(username, password, pendingUnknownChipUid)
        .then(function (result) {
          if (!result.ok || !result.body || !result.body.success) {
            showUnknownError((result.body && result.body.message) || 'Anmeldung fehlgeschlagen.');
            return;
          }
          closeUnknownChipModal();
          setStatus('', '');
          window.location.href = result.body.redirectUrl || '/';
        })
        .catch(function () {
          showUnknownError('Verbindung fehlgeschlagen.');
        });
    });
  }

  if (unknownCloseBtn) {
    unknownCloseBtn.addEventListener('click', closeUnknownChipModal);
  }
  if (unknownCancelBtn) {
    unknownCancelBtn.addEventListener('click', closeUnknownChipModal);
  }

  window.addEventListener('beforeunload', function () {
    if (serialPort) {
      serialPort.close().catch(function () {
        /* ignore */
      });
    }
    if (usbSession && usbApi()) {
      usbApi().close(usbSession);
    }
  });

  tryAutoConnect();
})();
