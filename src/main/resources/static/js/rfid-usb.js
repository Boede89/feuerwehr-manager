(function () {
  'use strict';

  var YSOFT_VENDOR_ID = 0x214c;
  var YSOFT_SERIAL_PRODUCT_ID = 0x0204;
  var USB_CLASS_COMM = 0x02;
  var USB_CLASS_CDC_DATA = 0x0a;
  var SET_LINE_CODING = 0x20;
  var SET_CONTROL_LINE_STATE = 0x22;

  function available() {
    return !!(navigator.usb && window.isSecureContext);
  }

  function isAndroid() {
    var ua = navigator.userAgent || '';
    if (/Android/i.test(ua)) {
      return true;
    }
    return !!(navigator.userAgentData && navigator.userAgentData.platform === 'Android');
  }

  function isWindows() {
    var ua = navigator.userAgent || '';
    if (/Windows/i.test(ua)) {
      return true;
    }
    return !!(navigator.userAgentData && navigator.userAgentData.platform === 'Windows');
  }

  function preferUsb() {
    if (!available()) {
      return false;
    }
    if (isAndroid()) {
      return true;
    }
    return !('serial' in navigator);
  }

  function canFallbackFromSerial() {
    return available() && !isWindows();
  }

  function isYsoftSerial(device) {
    return device
      && device.vendorId === YSOFT_VENDOR_ID
      && device.productId === YSOFT_SERIAL_PRODUCT_ID;
  }

  function findInterface(device, classCode) {
    var configuration = device.configuration || (device.configurations && device.configurations[0]);
    if (!configuration) {
      return null;
    }
    for (var i = 0; i < configuration.interfaces.length; i++) {
      var iface = configuration.interfaces[i];
      var alternate = iface.alternates && iface.alternates[0];
      if (alternate && alternate.interfaceClass === classCode) {
        return iface;
      }
    }
    return null;
  }

  function findEndpoint(iface, direction) {
    var alternate = iface && iface.alternates && iface.alternates[0];
    if (!alternate) {
      return null;
    }
    for (var i = 0; i < alternate.endpoints.length; i++) {
      var endpoint = alternate.endpoints[i];
      if (endpoint.direction === direction && endpoint.type === 'bulk') {
        return endpoint;
      }
    }
    return null;
  }

  async function getGrantedDevice() {
    if (!available()) {
      return null;
    }
    var devices = await navigator.usb.getDevices();
    for (var i = 0; i < devices.length; i++) {
      if (isYsoftSerial(devices[i])) {
        return devices[i];
      }
    }
    return null;
  }

  async function requestDevice() {
    return navigator.usb.requestDevice({
      filters: [{ vendorId: YSOFT_VENDOR_ID, productId: YSOFT_SERIAL_PRODUCT_ID }]
    });
  }

  async function setLineCoding(device, interfaceNumber, baudRate) {
    var buffer = new ArrayBuffer(7);
    var view = new DataView(buffer);
    view.setUint32(0, baudRate, true);
    view.setUint8(4, 0);
    view.setUint8(5, 0);
    view.setUint8(6, 8);
    var result = await device.controlTransferOut({
      requestType: 'class',
      recipient: 'interface',
      request: SET_LINE_CODING,
      value: 0,
      index: interfaceNumber
    }, buffer);
    if (!result || result.status !== 'ok') {
      throw new Error('Baudrate konnte nicht gesetzt werden.');
    }
  }

  async function setControlLineState(device, interfaceNumber, value) {
    await device.controlTransferOut({
      requestType: 'class',
      recipient: 'interface',
      request: SET_CONTROL_LINE_STATE,
      value: value,
      index: interfaceNumber
    });
  }

  async function open(device, baudRate) {
    if (!device) {
      throw new Error('Kein USB-Lesegerät ausgewählt.');
    }
    await device.open();
    try {
      if (device.configuration === null) {
        await device.selectConfiguration(1);
      }
      var controlInterface = findInterface(device, USB_CLASS_COMM);
      var dataInterface = findInterface(device, USB_CLASS_CDC_DATA);
      var inEndpoint = findEndpoint(dataInterface, 'in');
      if (!controlInterface || !dataInterface || !inEndpoint) {
        throw new Error('Der Leser stellt keine serielle USB-Schnittstelle bereit.');
      }
      await device.claimInterface(controlInterface.interfaceNumber);
      if (dataInterface.interfaceNumber !== controlInterface.interfaceNumber) {
        await device.claimInterface(dataInterface.interfaceNumber);
      }
      await setLineCoding(device, controlInterface.interfaceNumber, baudRate || 9600);
      await setControlLineState(device, controlInterface.interfaceNumber, 0x01);
      return {
        device: device,
        controlInterfaceNumber: controlInterface.interfaceNumber,
        inEndpointNumber: inEndpoint.endpointNumber,
        packetSize: inEndpoint.packetSize || 64
      };
    } catch (err) {
      try {
        if (device.opened) {
          await device.close();
        }
      } catch (closeErr) {
        /* ignore */
      }
      throw err;
    }
  }

  async function readLoop(session, onChunk, shouldContinue) {
    while (shouldContinue() && session && session.device && session.device.opened) {
      var result = await session.device.transferIn(session.inEndpointNumber, session.packetSize);
      if (!result || result.status !== 'ok') {
        throw new Error('USB-Lesefehler');
      }
      if (result.data && result.data.byteLength > 0) {
        onChunk(result.data);
      }
    }
  }

  async function close(session) {
    if (!session || !session.device) {
      return;
    }
    try {
      if (session.device.opened) {
        await setControlLineState(session.device, session.controlInterfaceNumber, 0x00);
      }
    } catch (err) {
      /* ignore */
    }
    try {
      if (session.device.opened) {
        await session.device.close();
      }
    } catch (err) {
      /* ignore */
    }
  }

  window.FwRfidUsb = {
    available: available,
    preferUsb: preferUsb,
    canFallbackFromSerial: canFallbackFromSerial,
    getGrantedDevice: getGrantedDevice,
    requestDevice: requestDevice,
    open: open,
    readLoop: readLoop,
    close: close
  };
})();
