(function () {
  'use strict';

  function normalizeUid(raw) {
    var cleaned = String(raw || '').trim().replace(/[\s:\-]/g, '').toUpperCase();
    if (/^[0-9A-F]{4,128}$/.test(cleaned)) {
      return cleaned;
    }
    var match = cleaned.match(/[0-9A-F]{4,128}/);
    return match ? match[0] : null;
  }

  function parseLines(buffer, chunkText, onLine) {
    var combined = buffer + chunkText;
    var lines = combined.split(/\r\n|\n|\r/);
    var rest = lines.pop() || '';
    lines.forEach(onLine);
    return rest;
  }

  function usbApi() {
    return window.FwRfidUsb || null;
  }

  function applyUid(targetInput, line) {
    var uid = normalizeUid(line);
    if (!uid) {
      return false;
    }
    targetInput.value = uid;
    if (typeof window.toast === 'function') {
      window.toast('Chip gelesen: ' + uid, 'success');
    }
    return true;
  }

  async function captureUsb(targetInput) {
    var usb = usbApi();
    if (!usb || !usb.available()) {
      throw new Error('USB-Lesegerät nur über HTTPS in Chrome verfügbar.');
    }
    var device = await usb.requestDevice();
    var session = await usb.open(device, 9600);
    var decoder = new TextDecoder();
    var buffer = '';
    var done = false;
    try {
      await usb.readLoop(session, function (chunk) {
        buffer = parseLines(buffer, decoder.decode(chunk), function (line) {
          if (applyUid(targetInput, line)) {
            done = true;
          }
        });
        if (done) {
          throw new Error('__RFID_DONE__');
        }
      }, function () {
        return !done;
      });
    } catch (err) {
      if (!err || err.message !== '__RFID_DONE__') {
        throw err;
      }
    } finally {
      await usb.close(session);
    }
  }

  async function captureSerial(targetInput) {
    var port = await navigator.serial.requestPort();
    await port.open({ baudRate: 9600 });
    var reader = port.readable.getReader();
    var decoder = new TextDecoder();
    var buffer = '';
    try {
      while (true) {
        var result = await reader.read();
        if (result.done) {
          break;
        }
        buffer = parseLines(buffer, decoder.decode(result.value), function (line) {
          if (applyUid(targetInput, line)) {
            throw new Error('__RFID_DONE__');
          }
        });
      }
    } catch (err) {
      if (err && err.message !== '__RFID_DONE__') {
        throw err;
      }
    } finally {
      try { reader.releaseLock(); } catch (e) { /* ignore */ }
      try { await port.close(); } catch (e) { /* ignore */ }
    }
  }

  async function captureOnce(targetInput) {
    if (!window.isSecureContext) {
      throw new Error('Lesegerät nur über HTTPS verfügbar.');
    }
    var usb = usbApi();
    if (usb && usb.preferUsb()) {
      await captureUsb(targetInput);
      return;
    }
    if (!('serial' in navigator)) {
      if (usb && usb.available()) {
        await captureUsb(targetInput);
        return;
      }
      throw new Error('Web Serial nur über HTTPS in Chrome/Brave verfügbar.');
    }
    try {
      await captureSerial(targetInput);
    } catch (err) {
      if (usb && usb.canFallbackFromSerial() && err && err.name === 'NotFoundError') {
        await captureUsb(targetInput);
        return;
      }
      throw err;
    }
  }

  function bindButton(btn) {
    var selector = btn.getAttribute('data-rfid-target');
    if (!selector) {
      return;
    }
    var input = document.querySelector(selector);
    if (!input) {
      return;
    }
    btn.addEventListener('click', async function () {
      var oldText = btn.textContent;
      btn.disabled = true;
      btn.textContent = 'Warte auf Chip …';
      try {
        await captureOnce(input);
      } catch (err) {
        var msg = err && err.message ? err.message : 'Chip konnte nicht gelesen werden.';
        if (typeof window.toast === 'function') {
          window.toast(msg, 'error');
        }
      } finally {
        btn.disabled = false;
        btn.textContent = oldText;
      }
    });
  }

  Array.prototype.forEach.call(document.querySelectorAll('[data-rfid-target]'), bindButton);
})();
