(function () {
  'use strict';

  function setHiddenFlag(form, name, value) {
    form.querySelectorAll('input[name="' + name + '"]').forEach(function (el) {
      el.remove();
    });
    var input = document.createElement('input');
    input.type = 'hidden';
    input.name = name;
    input.value = value ? 'true' : 'false';
    form.appendChild(input);
  }

  document.addEventListener('submit', function (event) {
    var form = event.target;
    if (!form || form.id !== 'anwesenheitsliste-form') {
      return;
    }
    if (form.getAttribute('data-offer-competencies') !== 'true') {
      return;
    }
    if (form.dataset.competencyDecided === 'true') {
      return;
    }
    event.preventDefault();
    event.stopImmediatePropagation();
    var question = window.FwConfirm
      ? window.FwConfirm.ask(
        'Möchten Sie bei den Teilnehmern Kompetenzen hinterlegen?',
        'Kompetenzen hinterlegen?',
        { confirmLabel: 'Ja', cancelLabel: 'Nein' }
      )
      : Promise.resolve(window.confirm('Möchten Sie bei den Teilnehmern Kompetenzen hinterlegen?'));
    question.then(function (yes) {
      setHiddenFlag(form, 'captureCompetencies', !!yes);
      form.dataset.competencyDecided = 'true';
      if (typeof form.requestSubmit === 'function') {
        form.requestSubmit();
      } else {
        form.submit();
      }
    });
  }, true);
})();
