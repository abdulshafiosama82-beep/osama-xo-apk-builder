/* Osama XO native bridge shim. __OSAMA_MODULES is replaced at build time. */
var __OSAMA_MODULES = [];
(function () {
  var M = __OSAMA_MODULES;
  function has(n) { return M.indexOf(n) >= 0; }
  var seq = 0, pending = {};

  window.__osamaResolve = function (id, json) {
    var p = pending[id];
    if (!p) return;
    delete pending[id];
    var o;
    try { o = JSON.parse(json); } catch (e) { o = { code: 'ERROR', message: 'bad json' }; }
    if (o.code === 'OK') p.resolve(o.data);
    else p.reject({ code: o.code || 'ERROR', message: o.message || '' });
  };

  function call(fn, args) {
    return new Promise(function (resolve, reject) {
      if (!window.__OsamaBridge || typeof window.__OsamaBridge[fn] !== 'function') {
        reject({ code: 'UNAVAILABLE', message: 'الجسر مش متاح' });
        return;
      }
      var id = 'r' + (++seq) + '_' + Math.floor(Math.random() * 1e6);
      pending[id] = { resolve: resolve, reject: reject };
      var raw;
      try {
        raw = window.__OsamaBridge[fn].apply(window.__OsamaBridge, [id].concat(args || []));
      } catch (e) {
        delete pending[id];
        reject({ code: 'ERROR', message: String(e) });
        return;
      }
      var o;
      try { o = JSON.parse(raw || '{}'); } catch (e) { o = { code: 'ERROR' }; }
      if (o.code !== 'PENDING') {
        delete pending[id];
        if (o.code === 'OK') resolve(o.data);
        else reject({ code: o.code || 'ERROR', message: o.message || '' });
      }
    });
  }

  function get(fn) {
    try {
      var o = JSON.parse(window.__OsamaBridge[fn]() || '{}');
      return o.code === 'OK' ? o.data : null;
    } catch (e) { return null; }
  }

  var api = {};
  if (has('wifi')) {
    api.wifi = {
      scan: function () { return call('wifiScan', []); },
      available: get('wifiAvailable') === true
    };
  }
  if (has('bluetooth')) {
    api.bluetooth = { scan: function () { return call('bluetoothScan', []); } };
  }
  if (has('notify')) {
    api.notify = {
      get permission() { var v = get('notifyPermission'); return v || 'prompt'; },
      request: function () { return call('notifyRequest', []); },
      show: function (o) { o = o || {}; return call('notifyShow', [o.title || '', o.body || '']); }
    };
  }
  if (has('torch')) {
    api.torch = {
      on: function () { return call('torchOn', []); },
      off: function () { return call('torchOff', []); },
      get state() { return get('torchState') === true; }
    };
  }
  if (has('vibrate')) {
    api.vibrate = { buzz: function (ms) { return call('vibrateBuzz', [String(ms || 200)]); } };
  }
  if (has('device')) {
    api.device = { info: function () { return call('deviceInfo', []); } };
  }
  window.OsamaNative = api;
  try { window.dispatchEvent(new Event('osamanative:ready')); } catch (e) { }
})();
