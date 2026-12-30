(function () {
  var form = document.getElementById('vehicle-test-alarm-form');
  if (!form) {
    return;
  }
  var manual = document.getElementById('vehicle-test-alarm-manual');
  function syncMode() {
    var selected = form.querySelector('input[name="dataMode"]:checked');
    var showManual = selected && selected.value === 'manual';
    if (manual) {
      manual.hidden = !showManual;
    }
    var title = document.getElementById('testAlarmTitle');
    var street = document.getElementById('testAlarmStreet');
    if (title) {
      title.required = !!showManual;
    }
    if (street) {
      street.required = !!showManual;
    }
  }
  form.querySelectorAll('[data-test-alarm-mode]').forEach(function (radio) {
    radio.addEventListener('change', syncMode);
  });
  syncMode();
})();
