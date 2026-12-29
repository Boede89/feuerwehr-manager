(function () {
  'use strict';

  function selectable(root) {
    if (!root) {
      return [];
    }
    return Array.prototype.slice.call(
      root.querySelectorAll('input[name="pick"], input[name="competencyId"]')
    ).filter(function (box) {
      return !box.disabled;
    });
  }

  function everyChecked(list) {
    return list.length > 0 && list.every(function (box) {
      return box.checked;
    });
  }

  function setChecked(list, checked) {
    list.forEach(function (box) {
      box.checked = checked;
    });
  }

  function syncRow(row) {
    var all = row.querySelector('.js-row-all');
    if (!all) {
      return;
    }
    all.checked = everyChecked(selectable(row));
  }

  function syncSection(section) {
    if (!section) {
      return;
    }
    var all = section.querySelector('.js-section-all');
    if (all) {
      all.checked = everyChecked(selectable(section));
    }
    section.querySelectorAll('tbody tr').forEach(syncRow);
  }

  document.querySelectorAll('.js-section-all').forEach(function (all) {
    all.addEventListener('change', function () {
      var section = all.closest('section');
      setChecked(selectable(section), all.checked);
      if (section) {
        section.querySelectorAll('.js-row-all').forEach(function (rowAll) {
          rowAll.checked = all.checked;
        });
      }
    });
  });

  document.querySelectorAll('.js-row-all').forEach(function (all) {
    all.addEventListener('change', function () {
      var row = all.closest('tr');
      setChecked(selectable(row), all.checked);
      syncSection(all.closest('section'));
    });
  });

  document.querySelectorAll('input[name="pick"], input[name="competencyId"]').forEach(function (box) {
    if (box.disabled) {
      return;
    }
    box.addEventListener('change', function () {
      syncSection(box.closest('section'));
    });
  });
})();
