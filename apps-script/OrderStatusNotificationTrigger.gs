function handleOrderStatusEdit(e) {
  if (!e || !e.range) {
    return;
  }

  var range = e.range;
  if (range.getNumRows() !== 1 || range.getNumColumns() !== 1) {
    return;
  }

  var row = range.getRow();
  var column = range.getColumn();
  if (row < 2 || column !== 8) {
    return;
  }

  var sheet = range.getSheet();
  var rowValues = sheet.getRange(row, 1, 1, 9).getValues()[0];
  var orderNumber = String(rowValues[0] || "").trim();
  var newStatus = String(rowValues[7] || "").trim();
  var fcmToken = String(rowValues[8] || "").trim();

  if (!orderNumber || !newStatus || !fcmToken) {
    return;
  }

  var oldStatus = String(e.oldValue || "").trim();
  if (oldStatus === newStatus || newStatus === "pending_review") {
    return;
  }

  sendOrderStatusNotification_(orderNumber, newStatus, fcmToken);
}

function sendOrderStatusNotification_(orderNumber, newStatus, fcmToken) {
  var normalizedStatus = normalizeOrderStatusForNotification_(newStatus);
  if (!normalizedStatus) {
    return;
  }

  var notificationBody = getOrderStatusNotificationBody_(normalizedStatus, orderNumber);
  if (!notificationBody) {
    return;
  }

  var payload = {
    message: {
      token: fcmToken,
      notification: {
        title: "Arma Tu Handroll",
        body: notificationBody
      },
      data: {
        orderNumber: String(orderNumber),
        status: String(normalizedStatus),
        source: "apps_script_status_change"
      },
      android: {
        priority: "high",
        notification: { tag: "order-" + orderNumber }
      }
    }
  };

  var response = UrlFetchApp.fetch(getFirebaseMessagingEndpoint_(), {
    method: "post",
    contentType: "application/json",
    headers: {
      Authorization: "Bearer " + getFirebaseMessagingAccessToken()
    },
    payload: JSON.stringify(payload),
    muteHttpExceptions: true
  });

  var responseCode = response.getResponseCode();
  if (responseCode < 200 || responseCode > 299) {
    var body = JSON.parse(response.getContentText() || "{}");
    if ((body.error && body.error.details || []).some(function(detail) { return detail.errorCode === "UNREGISTERED"; })) return;
    throw new Error("No se pudo enviar el aviso FCM (HTTP " + responseCode + ")");
  }

  console.log("Notificación de estado enviada para el pedido " + orderNumber);
}

function normalizeOrderStatusForNotification_(status) {
  var normalizedInput = String(status || "").trim().toLowerCase();
  var statuses = {
    accepted: "accepted",
    "aceptado": "accepted",
    preparing: "preparing",
    "en preparación": "preparing",
    "en preparacion": "preparing",
    ready: "ready",
    "listo para retirar": "ready",
    ready_for_pickup: "ready",
    rejected: "rejected",
    delivered: "delivered",
    "entregado": "delivered",
    cancelled: "cancelled",
    "cancelado": "cancelled",
    "eliminado": "cancelled"
  };

  return statuses[normalizedInput] || "";
}

function getOrderStatusNotificationBody_(normalizedStatus, orderNumber) {
  var messages = {
    accepted: "Tu pedido " + orderNumber + " fue aceptado.",
    preparing: "Estamos preparando tu pedido " + orderNumber + ".",
    ready: "Tu pedido " + orderNumber + " está listo para retirar.",
    delivered: "Tu pedido " + orderNumber + " fue entregado. ¡Gracias por tu compra!",
    rejected: "Tu pedido " + orderNumber + " fue rechazado. Consulta el motivo en Mis pedidos.",
    cancelled: "Tu pedido " + orderNumber + " fue cancelado."
  };

  return messages[normalizedStatus] || "";
}

function installOrderStatusTrigger() {
  var triggers = ScriptApp.getProjectTriggers();
  for (var i = 0; i < triggers.length; i++) {
    if (triggers[i].getHandlerFunction() === "handleOrderStatusEdit") {
      console.log("El trigger ya existe.");
      return;
    }
  }

  ScriptApp.newTrigger("handleOrderStatusEdit")
    .forSpreadsheet(ordersSpreadsheet_())
    .onEdit()
    .create();
  console.log("Trigger instalado correctamente.");
}


function installOrderNotificationDispatcher() {
  if (!ScriptApp.getProjectTriggers().some(function(trigger) {
    return trigger.getHandlerFunction() === "dispatchOrderNotifications";
  })) {
    ScriptApp.newTrigger("dispatchOrderNotifications").timeBased().everyMinutes(1).create();
  }
}

function dispatchOrderNotifications() {
  var sheet = ordersSpreadsheet_().getSheetByName("Hoja 1");
  if (!sheet || sheet.getLastRow() < 2) return;
  var pending = sheet.getRange(2, 14, sheet.getLastRow() - 1, 1).getValues();
  var processed = 0;
  for (var index = 0; index < pending.length && processed < 20; index++) {
    if (!pending[index][0]) continue;
    var row = index + 2;
    var job = updateNotificationQueue_(sheet, row, function(queue) {
      var item = queue[0];
      if (!item || item.retryAt > Date.now()) return null;
      item.retryAt = Date.now() + 10 * 60 * 1000;
      return item;
    }, true);
    if (!job) continue;
    processed++;
    var sent = false;
    try {
      if (job.token) sendOrderStatusNotification_(job.orderNumber, job.status, job.token);
      sent = true;
    } catch (error) {
      console.warn("Aviso de pedido pendiente de reintento: " + error.message);
    }
    updateNotificationQueue_(sheet, row, function(queue) {
      var item = queue[0];
      if (!item || item.id !== job.id) return null;
      if (sent) queue.shift();
      else {
        item.attempts++;
        item.retryAt = Date.now() + Math.min(60, Math.pow(2, item.attempts)) * 60 * 1000;
      }
      return item;
    });
  }
}

function updateNotificationQueue_(sheet, row, update, includeOrder) {
  var lock = LockService.getScriptLock();
  try {
    lock.waitLock(5000);
    var cell = sheet.getRange(row, 14);
    var queue = JSON.parse(cell.getValue() || "[]");
    var item = update(queue);
    if (item) {
      cell.setValue(queue.length ? JSON.stringify(queue) : "");
      SpreadsheetApp.flush();
    }
    if (!item || !includeOrder) return item;
    var values = sheet.getRange(row, 1, 1, 9).getValues()[0];
    return { id: item.id, status: item.status, orderNumber: String(values[0]), token: String(values[8] || "") };
  } finally {
    if (lock.hasLock()) lock.releaseLock();
  }
}
