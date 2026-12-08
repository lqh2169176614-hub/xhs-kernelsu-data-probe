(function () {
  function showFailure() {
    if (window.xhsWebUiReady) return;
    document.getElementById('state').textContent = '界面脚本未完成加载';
    document.getElementById('phase').textContent = '请退出 WebUI 后重开；仍失败时重新安装修复版模块。';
    document.getElementById('message').textContent = '可以先点击「取消扫描」停止后台扫描。完整报告不会被删除。';
    if (typeof ksu !== 'undefined' && typeof ksu.exec === 'function') {
      var cancel = document.getElementById('cancel');
      cancel.disabled = false;
      cancel.onclick = function () {
        if (window.xhsWebUiReady) return;
        var callback = 'xhsEmergencyCancel_' + Date.now();
        window[callback] = function () {
          document.getElementById('message').textContent = '已请求取消后台扫描。';
          delete window[callback];
        };
        ksu.exec("/system/bin/sh '/data/adb/modules/xhs_local_data_probe/probe.sh' cancel", '{}', callback);
      };
    }
  }
  window.addEventListener('error', showFailure);
  window.setTimeout(showFailure, 2500);
}());
