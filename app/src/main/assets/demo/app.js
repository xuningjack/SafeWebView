(function () {
  const logEl = document.getElementById("bridgeLog");
  const perfEl = document.getElementById("perfFooter");
  const btnPing = document.getElementById("btnPing");

  const start = performance.now();
  window.addEventListener("load", function () {
    const cost = (performance.now() - start).toFixed(1);
    perfEl.textContent = "Origin: " + window.location.origin + " | Local Asset Load: " + cost + " ms";
  });

  if (window.JackBridge && typeof window.JackBridge.onReply === "function") {
    window.JackBridge.onReply(function (reply) {
      logEl.textContent = reply;
    });
  } else if (window.JackNativeBridge) {
    window.JackNativeBridge.onmessage = function (ev) {
      logEl.textContent = ev.data;
    };
  }

  btnPing.addEventListener("click", function () {
    const payload = JSON.stringify({ action: "ping", ts: Date.now() });
    if (window.JackBridge && typeof window.JackBridge.send === "function") {
      window.JackBridge.send(payload);
    } else if (window.JackNativeBridge && typeof window.JackNativeBridge.postMessage === "function") {
      window.JackNativeBridge.postMessage(payload);
    } else {
      logEl.textContent = "Bridge unavailable on this origin.";
    }
  });
})();
