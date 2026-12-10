
(function () {
  if (!/^https?:$/.test(location.protocol)) return;
  var run = function () { __CODE__ };
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', run, { once: true });
  } else { run(); }
})();
