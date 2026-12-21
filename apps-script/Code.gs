function ordersSpreadsheet_() {
  var spreadsheetId = String(PropertiesService.getScriptProperties().getProperty("ORDERS_SPREADSHEET_ID") || "").trim();
  if (!spreadsheetId) throw new Error("Configura ORDERS_SPREADSHEET_ID con el ID de la hoja de pedidos");
  return SpreadsheetApp.openById(spreadsheetId);
}

function doPost(e) {
  try {
    var data = JSON.parse(e.postData.contents);

    if (data.action === "processWebpayCallback") {
      return processWebpayCallback_(data);
    }

    if (data.action === "createWebpayTransaction") {
      return createJsonResponse({ success: false, message: "Webpay está deshabilitado. Actualiza la app para pagar por transferencia." });
    }

    if (data.action === "refreshOrderNotifications") return refreshOrderNotifications_(data);

    if (data.action === "listOrderStatuses") return listOrderStatuses_(data.orderNumbers);

    if (data.action === "createTransferOrder") return createOrder_(data.order || {});

    if (data.action === "signInAdmin") return signInAdmin_(data);
    if (data.action === "signOutAdmin") return signOutAdmin_(data);
    if (["getSettings", "saveBank", "setDevice"].indexOf(data.action) !== -1) {
      if (!hasAdminSession_(data)) return adminSessionRequired_();
      if (data.action === "getSettings") return createJsonResponse(settingsSnapshot_());
      return changeSettings_(data);
    }
    if (data.action === "updateMenu") {
      if (!hasAdminSession_(data)) return adminSessionRequired_();
      return updateMenu_(data);
    }

    if (data.action === "salesReport" || data.action === "closeCash") {
      if (!hasAdminSession_(data)) return adminSessionRequired_();
      return data.action === "closeCash" ? closeCash_(data) :
        createJsonResponse({success: true, report: salesReport_(data.period, data.offset)});
    }

    if (data.action === "listOrders" || data.action === "listPayments") {
      if (!hasAdminSession_(data)) return adminSessionRequired_();
      if (data.action === "listOrders") return listOrders_();
      reconcileWebpayOrdersForRead_([]);
      return listPayments_();
    }

    if (data.action === "updateOrderStatus") {
      if (!hasAdminSession_(data)) return adminSessionRequired_();
      return updateOrderStatus_(data);
    }

    if (data.action === "registerPayment") {
      if (!hasAdminSession_(data)) return adminSessionRequired_();
      return registerPayment_(data);
    }

    if (data.action === "rejectOrder") {
      if (!hasAdminSession_(data)) return adminSessionRequired_();
      return rejectOrder_(data);
    }
    if (data.action === "reportTransfer") {
      return reportTransfer_(data);
    }
    if (data.action === "verifyTransferAndPrepare") {
      if (!hasAdminSession_(data)) return adminSessionRequired_();
      return confirmTransfer_(data);
    }

    return createJsonResponse({ success: false, message: "Actualiza la app para hacer un pedido por transferencia" });

  } catch (error) {
    return createJsonResponse({
      success: false,
      message: "No fue posible procesar la solicitud"
    });
  }
}

// Gradle also packages this JSON as the offline menu for the installed app.
var DEFAULT_MENU_ = {
  "products": [
    {"id":1,"name":"Handroll","price":3500,"chargesExtraBases":true,"description":"Elige una proteína, una base y un vegetal incluidos en el precio."},
    {"id":2,"name":"SushiBurger","price":5500,"chargesExtraBases":false,"description":"Arroz y nori con palta y queso crema opcionales."},
    {"id":3,"name":"SushiPleto","price":5000,"chargesExtraBases":false,"description":"Personaliza las proteínas y los vegetales. Incluye palta y queso crema opcionales."},
    {"id":4,"name":"Gohan","price":6500,"chargesExtraBases":false,"description":"Base de arroz con palta y queso crema opcionales."}
  ],
  "proteins": ["Camarón","Carne","Kanikama","Palmito","Champiñón","Pollo"],
  "bases": ["Palta","Queso crema"],
  "vegetables": ["Cebollín","Ciboulette","Choclo"],
  "proteinExtra":1000, "baseExtra":1000, "vegetableExtra":500
};
var TRANSFER_CATALOG_ = {};
DEFAULT_MENU_.products.forEach(function(product) { TRANSFER_CATALOG_[product.id] = product; });

function localDate_(pattern) {
  return Utilities.formatDate(new Date(), ordersSpreadsheet_().getSpreadsheetTimeZone(), pattern);
}

function storeMenu_() {
  var saved = JSON.parse(PropertiesService.getScriptProperties().getProperty("STORE_MENU") || "{}");
  var menu = Object.assign({}, DEFAULT_MENU_, {
    revision: saved.revision || 0, enabled: saved.enabled !== false,
    start: saved.start || "", end: saved.end || "",
    unavailable: saved.unavailable || [], disabledProducts: saved.disabledProducts || []
  });
  menu.products = DEFAULT_MENU_.products.map(function(product) {
    return Object.assign({}, product, {price: saved.prices && saved.prices[product.id] || product.price});
  });
  ["proteinExtra", "baseExtra", "vegetableExtra"].forEach(function(field) {
    if (saved[field] !== undefined) menu[field] = saved[field];
  });
  menu.open = menu.enabled;
  menu.hours = "";
  if (menu.start && menu.end) {
    var time = localDate_("HH:mm");
    menu.hours = menu.start + " a " + menu.end;
    var inHours = menu.start < menu.end ? time >= menu.start && time < menu.end :
      time >= menu.start || time < menu.end;
    menu.open = menu.enabled && inHours;
  }
  return menu;
}

function waitingMinutes_(rows) {
  return rows.reduce(function(sum, row) {
    return sum + (["preparing", "accepted", "payment_confirmed"].indexOf(row[7]) !== -1 ?
      Math.max(0, Number(row[3]) || 0) * 5 : 0);
  }, 0);
}

function publicMenu_() {
  var menu = storeMenu_();
  var sheet = ordersSpreadsheet_().getSheetByName("Hoja 1");
  var count = sheet.getLastRow() - 1;
  menu.waitMinutes = count > 0 ? waitingMinutes_(sheet.getRange(2, 1, count, 8).getValues()) : 0;
  return createJsonResponse({success: true, menu: menu});
}

function updateMenu_(data) {
  var lock = LockService.getScriptLock();
  try {
    lock.waitLock(10000);
    if (!hasAdminSession_(data)) return adminSessionRequired_();
    var current = storeMenu_();
    var next = data.menu;
    if (!next || next.revision !== current.revision) {
      return createJsonResponse({success: false, message: "Otro administrador actualizó el menú. Vuelve a cargarlo."});
    }
    var times = [next.start, next.end];
    var validHours = times.every(function(t) { return t === ""; }) ||
      (times[0] !== times[1] && times.every(function(t) { return typeof t === "string" && /^([01]\d|2[0-3]):[0-5]\d$/.test(t); }));
    var ingredients = current.proteins.concat(current.bases, current.vegetables);
    var ids = current.products.map(function(product) { return product.id; });
    var prices = {};
    if (typeof next.enabled !== "boolean" || !validHours ||
        !validSelections_(next.unavailable, ingredients) || !validSelections_(next.disabledProducts, ids) ||
        !next.prices || !ids.every(function(id) {
          prices[id] = next.prices[id];
          return Number.isInteger(prices[id]) && prices[id] > 0 && prices[id] <= 100000;
        }) || ![next.proteinExtra, next.baseExtra, next.vegetableExtra].every(function(n) {
          return Number.isInteger(n) && n >= 0 && n <= 10000;
        })) {
      return createJsonResponse({success: false, message: "Revisa los precios, productos y horarios."});
    }
    var config = {
      revision: current.revision + 1, enabled: next.enabled, start: next.start, end: next.end,
      unavailable: next.unavailable, disabledProducts: next.disabledProducts, prices: prices,
      proteinExtra: next.proteinExtra, baseExtra: next.baseExtra, vegetableExtra: next.vegetableExtra
    };
    PropertiesService.getScriptProperties().setProperty("STORE_MENU", JSON.stringify(config));
    return createJsonResponse({success: true, menu: storeMenu_()});
  } finally {
    if (lock.hasLock()) lock.releaseLock();
  }
}

function validSelections_(values, allowed) {
  return Array.isArray(values) && values.every(function(value, index) {
    return allowed.indexOf(value) !== -1 && values.indexOf(value) === index;
  });
}

function priceTransferOrder_(items, menu) {
  menu = menu || storeMenu_();
  if (!Array.isArray(items) || items.length === 0 || items.length > 100) return null;
  var amount = 0;
  var quantity = 0;
  var summary = [];
  var unitPrices = [];
  for (var index = 0; index < items.length; index++) {
    var item = items[index];
    if (!item || !Number.isInteger(item.productId) || !Number.isInteger(item.quantity) ||
        item.quantity < 1 || item.quantity > 100) return null;
    var product = menu.products.find(function(entry) { return entry.id === item.productId; });
    if (menu.disabledProducts.indexOf(item.productId) !== -1) return null;
    if (!product || !validSelections_(item.proteins, menu.proteins) ||
        !validSelections_(item.bases, menu.bases) ||
        !validSelections_(item.vegetables, menu.vegetables)) return null;
    if (item.proteins.concat(item.bases, item.vegetables).some(function(name) {
      return menu.unavailable.indexOf(name) !== -1;
    })) return null;
    var extra = Math.max(0, item.proteins.length - 1) * menu.proteinExtra +
      Math.max(0, item.vegetables.length - 1) * menu.vegetableExtra +
      (product.chargesExtraBases ? Math.max(0, item.bases.length - 1) * menu.baseExtra : 0);
    amount += (product.price + extra) * item.quantity;
    quantity += item.quantity;
    var selections = [];
    if (item.proteins.length) selections.push("Proteínas: " + item.proteins.join(", "));
    if (product.chargesExtraBases) {
      if (item.bases.length) selections.push("Bases: " + item.bases.join(", "));
    } else {
      selections.push(item.bases.length ? "Bases incluidas: " + item.bases.join(", ") : "Sin palta ni queso crema");
    }
    if (item.vegetables.length) selections.push("Vegetales: " + item.vegetables.join(", "));
    unitPrices.push(product.price + extra);
    summary.push(product.name + " x" + item.quantity + (selections.length ? " (" + selections.join("; ") + ")" : ""));
  }
  return { amount: amount, quantity: quantity, products: summary.join(" | "), unitPrices: unitPrices };
}

function sheetLiteral_(text) {
  // La comilla inicial indica a Sheets que la celda contiene texto.
  return "'" + text;
}

function createOrder_(data) {
  var orderNumber = typeof data.pedido_numero === "string" ? data.pedido_numero.trim() : "";
  if (!/^PED-[A-Z0-9-]{5,40}$/.test(orderNumber)) {
    return createJsonResponse({ success: false, code: "ORDER_NOT_SAVED", message: "El número del pedido no es válido" });
  }
  var username = typeof data.nombre_usuario === "string" ? data.nombre_usuario.trim() : "";
  if (!username || username.length > 120) return createJsonResponse({ success: false, code: "ORDER_NOT_SAVED", message: "El nombre del cliente no es válido" });
  var token = typeof data.fcm_token === "string" ? data.fcm_token.trim() : "";
  if (token && !/^[A-Za-z0-9:_-]{1,4096}$/.test(token)) {
    return createJsonResponse({ success: false, code: "ORDER_NOT_SAVED", message: "El identificador de notificaciones no es válido" });
  }
  if (!Array.isArray(data.items) || data.items.length === 0 || data.items.length > 100) {
    return createJsonResponse({ success: false, code: "ORDER_NOT_SAVED", message: "Revisa los productos y las cantidades del pedido" });
  }
  var notificationKey = String(data.notificationKey || "");
  if (notificationKey && !/^[a-f0-9-]{36}$/i.test(notificationKey)) {
    return createJsonResponse({ success: false, code: "ORDER_NOT_SAVED", message: "Clave de avisos inválida" });
  }
  var fingerprint = "SHA256-" + sha256_(JSON.stringify([username, data.items.map(function(item) {
    item = item || {};
    return [item.productId, item.quantity, item.proteins, item.bases, item.vegetables];
  })]));
  var lock = LockService.getScriptLock();
  try {
    lock.waitLock(10000);
    var spreadsheet = ordersSpreadsheet_();
    var sheet = spreadsheet.getSheetByName("Hoja 1");
    if (!sheet) return createJsonResponse({ success: false, message: "No se encontró la hoja de pedidos" });
    if (sheet.getLastRow() >= 2) {
      var existing = sheet.getRange(2, 1, sheet.getLastRow() - 1, 13).getValues();
      for (var index = 0; index < existing.length; index++) {
        if (String(existing[index][0]).trim() === orderNumber) {
          var row = existing[index];
          var previous = { minutes: parseInt(row[5], 10) || Number(row[3]) * 5, amount: Number(row[4]), products: String(row[2]), quantity: Number(row[3]) };
          var legacyPrice = row[12] ? null : priceTransferOrder_(data.items);
          var matches = row[12] ? row[12] === fingerprint : legacyPrice &&
            previous.amount === data.expectedTotal && previous.products === legacyPrice.products && row[6] === username;
          if (row[11] !== "transfer_whatsapp" || !matches) {
            return createJsonResponse({ success: false, code: "ORDER_NOT_SAVED", message: "El número corresponde a otro pedido. Vuelve al carrito." });
          }
          return transferOrderReceipt_(orderNumber, previous);
        }
      }
    }
    if (!getTransferAccount_()) {
      return createJsonResponse({ success: false, code: "ORDER_NOT_SAVED", message: "La cuenta para transferencias aún no está configurada" });
    }
    var menu = storeMenu_();
    if (!menu.open) {
      return createJsonResponse({success: false, code: "ORDER_NOT_SAVED", message: "Local cerrado. Conservamos tu carrito."});
    }
    var pricing = priceTransferOrder_(data.items, menu);
    if (!pricing) return createJsonResponse({ success: false, code: "ORDER_NOT_SAVED", message: "Hay productos o ingredientes no disponibles. Revisa tu carrito." });
    if (data.expectedTotal !== pricing.amount) {
      return createJsonResponse({ success: false, code: "PRICE_CHANGED", message: "El total cambió. Revisa los precios antes de confirmar.",
        amount: pricing.amount, unitPrices: pricing.unitPrices });
    }
    pricing.minutes = waitingMinutes_(existing || []) + pricing.quantity * 5;
    sheet.appendRow([
      orderNumber, Utilities.formatDate(new Date(), spreadsheet.getSpreadsheetTimeZone(), "yyyy-MM-dd HH:mm:ss"),
      pricing.products, pricing.quantity, pricing.amount, pricing.minutes + " minutos", sheetLiteral_(username),
      "pending_review", token, "", "", "transfer_whatsapp", fingerprint, "", notificationKey ? sha256_(notificationKey) : ""
    ]);
    SpreadsheetApp.flush();
    return transferOrderReceipt_(orderNumber, pricing);
  } catch (error) {
    return createJsonResponse({ success: false, message: error.toString() });
  } finally {
    if (lock.hasLock()) lock.releaseLock();
  }
}

function refreshOrderNotifications_(data) {
  if (typeof data.token !== "string" || !/^[A-Za-z0-9:_-]{1,4096}$/.test(data.token) ||
      !Array.isArray(data.orders) || data.orders.length > 50) {
    return createJsonResponse({ success: false, message: "Datos de avisos inválidos" });
  }
  var credentials = createSafeMap_();
  data.orders.forEach(function(order) { credentials[order.number] = String(order.key || ""); });
  var lock = LockService.getScriptLock();
  try {
    lock.waitLock(10000);
    var sheet = ordersSpreadsheet_().getSheetByName("Hoja 1");
    var rows = sheet.getLastRow() > 1 ? sheet.getRange(2, 1, sheet.getLastRow() - 1, 15).getValues() : [];
    rows.forEach(function(row, index) {
      var key = credentials[row[0]];
      if (key === undefined || row[8] === data.token || ["rejected", "delivered", "cancelled"].indexOf(row[7]) !== -1) return;
      var owner = row[14] ? key && equalAdminValues_(row[14], sha256_(key)) :
        typeof data.previousToken === "string" && data.previousToken && row[8] === data.previousToken;
      if (owner) sheet.getRange(index + 2, 9).setValue(data.token);
    });
    SpreadsheetApp.flush();
    return createJsonResponse({ success: true });
  } finally {
    if (lock.hasLock()) lock.releaseLock();
  }
}

function transferOrderReceipt_(orderNumber, pricing) {
  return createJsonResponse({
    success: true, transferCheckout: true, orderNumber: orderNumber,
    amount: pricing.amount, products: pricing.products, quantity: pricing.quantity, minutes: pricing.minutes
  });
}

function getTransferAccount_() {
  var properties = PropertiesService.getScriptProperties();
  var account = {
    bank: String(properties.getProperty("TRANSFER_BANK") || "").trim(),
    accountType: String(properties.getProperty("TRANSFER_ACCOUNT_TYPE") || "").trim(),
    accountNumber: String(properties.getProperty("TRANSFER_ACCOUNT_NUMBER") || "").trim(),
    holder: String(properties.getProperty("TRANSFER_HOLDER") || "").trim(),
    holderRut: String(properties.getProperty("TRANSFER_HOLDER_RUT") || "").trim(),
    email: String(properties.getProperty("TRANSFER_EMAIL") || "").trim()
  };
  var required = [account.bank, account.accountType, account.accountNumber, account.holder, account.holderRut];
  return required.every(function(value) { return value && value.toUpperCase() !== "CONFIGURAR"; }) ? account : null;
}

function getTransferDetails_(orderNumber) {
  var requestedOrder = String(orderNumber || "").trim();
  var sheet = ordersSpreadsheet_().getSheetByName("Hoja 1");
  var account = getTransferAccount_();
  if (requestedOrder && sheet && account && sheet.getLastRow() >= 2) {
    var rows = sheet.getRange(2, 1, sheet.getLastRow() - 1, 12).getValues();
    for (var index = rows.length - 1; index >= 0; index--) {
      var row = rows[index];
      if (String(row[0]).trim() !== requestedOrder) continue;
      var payment = getLatestPaymentsMap_()[requestedOrder];
      if (row[11] === "transfer_whatsapp" && row[7] === "pending_review" &&
          (!payment || payment.paymentStatus !== "confirmed")) {
        return createJsonResponse({ success: true, account: account, amount: Number(row[4]) });
      }
      break;
    }
  }
  return createJsonResponse({ success: false, message: "Los datos de transferencia no están disponibles para este pedido" });
}

function doGet(e) {
  try {
    if (e.parameter.action === "menu") {
      return publicMenu_();
    }
    if (e.parameter.action === "transferDetails") {
      return getTransferDetails_(e.parameter.orderNumber);
    }
    if (e.parameter.action === "openWebpay") {
      return openWebpayForm_(e.parameter.token);
    }
    if (e.parameter.action === "webpayStatus") {
      return getWebpayStatus_(e.parameter.orderNumber);
    }
    if (["validateAdminDevice", "signInAdmin", "signOutAdmin", "listOrders", "listPayments"].indexOf(e.parameter.action) !== -1) {
      return createJsonResponse({ success: false, message: "Actualiza la app para acceder al panel de administración" });
    }

    var orderNumber = e.parameter.orderNumber;

    if (!orderNumber || orderNumber.trim() === "") {
      return createJsonResponse({
        success: false,
        message: "Debe indicar el número del pedido"
      });
    }

    var sheet = ordersSpreadsheet_()
      .getSheetByName("Hoja 1");

    if (!sheet) {
      return createJsonResponse({
        success: false,
        message: "No se encontró la hoja de pedidos"
      });
    }

    var lastRow = sheet.getLastRow();

    if (lastRow < 2) {
      return createJsonResponse({
        success: false,
        message: "No se encontró el pedido solicitado"
      });
    }

    var rows = sheet
      .getRange(2, 1, lastRow - 1, 12)
      .getValues();

    for (var index = rows.length - 1; index >= 0; index--) {
      var storedOrderNumber = String(rows[index][0]).trim();

      if (storedOrderNumber === orderNumber.trim()) {
        var webpayStatus = rows[index][11] === "transfer_whatsapp" ? null : reconcileWebpayOrder_(storedOrderNumber, true);
        return createJsonResponse(customerOrderStatus_(rows[index], getLatestPaymentsMap_()[storedOrderNumber], webpayStatus));
      }
    }

    return createJsonResponse({
      success: false,
      message: "No se encontró el pedido solicitado"
    });

  } catch (error) {
    return createJsonResponse({
      success: false,
      message: error.toString()
    });
  }
}


function listOrderStatuses_(orderNumbers) {
  if (!Array.isArray(orderNumbers) || orderNumbers.length > 50 ||
      !orderNumbers.every(function(number) { return typeof number === "string" && number.length > 0 && number.length <= 64; })) {
    return createJsonResponse({ success: false, message: "La lista de pedidos no es válida" });
  }
  var requested = createSafeMap_();
  orderNumbers.forEach(function(number) { requested[number] = true; });
  var sheet = ordersSpreadsheet_().getSheetByName("Hoja 1");
  if (!sheet) return createJsonResponse({ success: false, message: "No se encontró la hoja de pedidos" });
  var lastRow = sheet.getLastRow();
  var rows = lastRow >= 2 ? sheet.getRange(2, 1, lastRow - 1, 12).getValues() : [];
  var matching = [];
  for (var index = rows.length - 1; index >= 0; index--) {
    var number = String(rows[index][0]).trim();
    if (!requested[number]) continue;
    matching.push(rows[index]);
    delete requested[number];
  }
  var legacyNumbers = matching.filter(function(row) { return row[11] !== "transfer_whatsapp"; })
    .map(function(row) { return String(row[0]).trim(); });
  var webpay = legacyNumbers.length ? reconcileWebpayOrdersForRead_(legacyNumbers) : createSafeMap_();
  var payments = matching.length ? getLatestPaymentsMap_() : createSafeMap_();
  var updates = matching.map(function(row) {
    var number = String(row[0]).trim();
    return customerOrderStatus_(row, payments[number], webpay[number]);
  });
  return createJsonResponse({ success: true, orders: updates });
}

function customerOrderStatus_(row, payment, webpayStatus) {
  var storedStatus = String(row[7] || "").trim() || "pending_review";
  var response = {
    success: true,
    orderNumber: String(row[0]).trim(),
    status: storedStatus,
    paymentStatus: webpayStatus === "confirmed" ? "confirmed" : (payment ? payment.paymentStatus : (webpayStatus || "pending")),
    paymentMethod: webpayStatus === "confirmed" ? "webpay" : (payment ? payment.paymentMethod : (row[11] === "transfer_whatsapp" ? "transfer" : ""))
  };
  if (storedStatus === "rejected") {
    response.rejectionReason = String(row[9] || "").trim();
    response.rejectionDetail = String(row[10] || "").trim();
  }
  return response;
}

function listOrders_() {
  var ordersSheet = ordersSpreadsheet_()
    .getSheetByName("Hoja 1");

  if (!ordersSheet) {
    return createJsonResponse({
      success: false,
      message: "No se encontró la hoja de pedidos"
    });
  }

  var ordersLastRow = ordersSheet.getLastRow();
  var orders = [];

  if (ordersLastRow >= 2) {
    var orderRows = ordersSheet.getRange(2, 1, ordersLastRow - 1, 12).getValues();
    var recentStart = Math.max(0, orderRows.length - 50);
    orderRows = orderRows.filter(function(row, index) {
      return index >= recentStart || ["delivered", "rejected", "cancelled"].indexOf(String(row[7]).trim()) === -1;
    });
    var timeZone = ordersSpreadsheet_().getSpreadsheetTimeZone();
    var listedOrderNumbers = [];
    for (var listedIndex = 0; listedIndex < orderRows.length; listedIndex++) {
      var listedOrderNumber = String(orderRows[listedIndex][0] || "").trim();
      if (listedOrderNumber) listedOrderNumbers.push(listedOrderNumber);
    }
    var webpayStates = reconcileWebpayOrdersForRead_(listedOrderNumbers);
    var latestPayments = getLatestPaymentsMap_();

    for (var orderIndex = orderRows.length - 1; orderIndex >= 0; orderIndex--) {
      var orderRow = orderRows[orderIndex];
      var orderNumber = String(orderRow[0] || "").trim();
      if (orderNumber === "") {
        continue;
      }
      var dateTime = orderRow[1] instanceof Date
        ? Utilities.formatDate(orderRow[1], timeZone, "yyyy-MM-dd HH:mm:ss")
        : String(orderRow[1]);


      var payment = latestPayments[orderNumber];
      var effectivePaymentStatus = webpayStates[orderNumber] === "confirmed"
        ? "confirmed" : (payment ? payment.paymentStatus : (webpayStates[orderNumber] || "pending"));

      orders.push({
        orderNumber: orderNumber,
        dateTime: dateTime,
        products: String(orderRow[2]),
        totalQuantity: Number(orderRow[3]) || 0,
        totalPaid: Number(orderRow[4]) || 0,
        estimatedTime: String(orderRow[5]),
        customerName: String(orderRow[6]),
        status: String(orderRow[7]).trim() || "pending_review",
        paymentStatus: effectivePaymentStatus,
        paymentMethod: payment ? payment.paymentMethod : (orderRow[11] === "transfer_whatsapp" ? "transfer" : ""),
        transferVerificationRequired: orderRow[11] === "transfer_whatsapp",
        paidAmount: payment ? payment.amount : 0,
        rejectionReason: String(orderRow[9] || "").trim(),
        rejectionDetail: String(orderRow[10] || "").trim()
      });
    }
  }

  return createJsonResponse({
    success: true,
    orders: orders
  });
}

function sha256_(value) {
  return Utilities.base64EncodeWebSafe(Utilities.computeDigest(Utilities.DigestAlgorithm.SHA_256, value));
}

function equalAdminValues_(expected, actual) {
  if (expected.length !== actual.length) return false;
  var difference = 0;
  for (var index = 0; index < expected.length; index++) {
    difference |= expected.charCodeAt(index) ^ actual.charCodeAt(index);
  }
  return difference === 0;
}

// Called with the script lock held. Sensitive operations share the sign-in attempt limit.
function checkAdminPin_(pin, supplied, deviceKey) {
  var now = Date.now();
  var properties = PropertiesService.getScriptProperties();
  var attemptsKey = "admin_attempts_" + deviceKey;
  var attempts = JSON.parse(properties.getProperty(attemptsKey) || "null");
  if (!attempts || attempts.until <= now) attempts = { count: 0, until: now + 15 * 60 * 1000 };
  if (attempts.count >= 5) {
    return createJsonResponse({ success: false, message: "Demasiados intentos. Espera 15 minutos para volver a ingresar." });
  }
  if (!equalAdminValues_(pin, supplied)) {
    attempts.count++;
    properties.setProperty(attemptsKey, JSON.stringify(attempts));
    return createJsonResponse({ success: false, message: "PIN incorrecto" });
  }
  properties.deleteProperty(attemptsKey);
  return null;
}

function settingsSnapshot_() {
  var sheet = ordersSpreadsheet_().getSheetByName("ADMIN_DEVICES");
  var devices = sheet.getRange(2, 1, sheet.getLastRow() - 1, 3).getValues().filter(function(row) {
    return !!row[0];
  }).map(function(row) {
    return {id: String(row[0]), label: String(row[1] || ""), active: String(row[2]).trim().toLowerCase() === "true"};
  });
  var account = getTransferAccount_();
  return {success: true, account: account, devices: devices,
    revision: sha256_(JSON.stringify([account, devices]))};
}

function changeSettings_(data) {
  var lock = LockService.getScriptLock();
  try {
    lock.waitLock(10000);
    if (!hasAdminSession_(data)) return adminSessionRequired_();
    var properties = PropertiesService.getScriptProperties();
    var denied = checkAdminPin_(properties.getProperty("ADMIN_PIN"), typeof data.pin === "string" ? data.pin : "",
      sha256_(data.installationId));
    if (denied) return denied;
    var current = settingsSnapshot_();
    if (data.revision !== current.revision) {
      return createJsonResponse({success: false, message: "La configuración cambió. Actualiza antes de guardar."});
    }
    var book = ordersSpreadsheet_();
    if (data.action === "setDevice") {
      var id = data.id;
      var label = typeof data.label === "string" ? data.label.trim() : "";
      var sheet = book.getSheetByName("ADMIN_DEVICES");
      var rows = sheet.getRange(2, 1, sheet.getLastRow() - 1, 3).getValues();
      var matches = [];
      rows.forEach(function(row, i) { if (String(row[0]) === id) matches.push(i + 2); });
      if (typeof id !== "string" || !id || id === data.installationId || typeof data.active !== "boolean" ||
          (!matches.length && (!/^[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}$/.test(id) ||
            !data.active || !label || label.length > 60))) {
        return createJsonResponse({success: false, message: "Revisa el ID y el nombre. No puedes quitar tu propio acceso."});
      }
      properties.deleteProperty("admin_session_" + sha256_(id));
      if (!matches.length) sheet.appendRow([id, sheetLiteral_(label), true]);
      else matches.forEach(function(row) { sheet.getRange(row, 3).setValue(data.active); });
      SpreadsheetApp.flush();
    } else if (data.action === "saveBank") {
      var a = data.account || {};
      var values = [a.bank, a.accountType, a.accountNumber, a.holder, a.holderRut, a.email];
      if (!values.every(function(value, i) {
        return typeof value === "string" && (i === 5 || value.trim()) && value.trim().toUpperCase() !== "CONFIGURAR" &&
          value.length <= 120 && !/[\u0000-\u001F]/.test(value);
      }) || (a.email && !/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(a.email))) {
        return createJsonResponse({success: false, message: "Revisa los datos de la cuenta."});
      }
      var orders = book.getSheetByName("Hoja 1");
      if (orders.getLastRow() > 1 && orders.getRange(2, 1, orders.getLastRow() - 1, 12).getValues().some(function(row) {
        return row[11] === "transfer_whatsapp" && row[7] === "pending_review";
      })) {
        return createJsonResponse({success: false, message: "Hay transferencias en revisión. Resuélvelas antes de cambiar la cuenta."});
      }
      properties.setProperties({
        TRANSFER_BANK: a.bank.trim(), TRANSFER_ACCOUNT_TYPE: a.accountType.trim(), TRANSFER_ACCOUNT_NUMBER: a.accountNumber.trim(),
        TRANSFER_HOLDER: a.holder.trim(), TRANSFER_HOLDER_RUT: a.holderRut.trim(), TRANSFER_EMAIL: a.email.trim()
      }, false);
    }
    return createJsonResponse(settingsSnapshot_());
  } finally {
    if (lock.hasLock()) lock.releaseLock();
  }
}

function signInAdmin_(data) {
  if (typeof data.installationId !== "string" || !isAdminDeviceAuthorized_(data.installationId)) {
    return createJsonResponse({ success: false, code: "DEVICE_NOT_AUTHORIZED", message: "Dispositivo no autorizado" });
  }
  var properties = PropertiesService.getScriptProperties();
  var pin = properties.getProperty("ADMIN_PIN") || "";
  if (!/^\d{8}$/.test(pin) || /^(\d)\1{7}$/.test(pin)) {
    return createJsonResponse({ success: false, message: "Configura un PIN de administrador válido en el servidor" });
  }
  var supplied = typeof data.pin === "string" ? data.pin : "";
  var lock = LockService.getScriptLock();
  try {
    lock.waitLock(10000);
    var now = Date.now();
    var deviceKey = sha256_(data.installationId);
    if (!isAdminDeviceAuthorized_(data.installationId) || properties.getProperty("ADMIN_PIN") !== pin) {
      return adminSessionRequired_();
    }
    var denied = checkAdminPin_(pin, supplied, deviceKey);
    if (denied) return denied;
    var token = Utilities.getUuid() + Utilities.getUuid();
    var expiresAt = now + 8 * 60 * 60 * 1000;
    properties.setProperty("admin_session_" + deviceKey, JSON.stringify({
      tokenHash: sha256_(token),
      pinHash: sha256_(pin),
      expiresAt: expiresAt
    }));
    return createJsonResponse({ success: true, sessionToken: token, expiresAt: expiresAt });
  } finally {
    if (lock.hasLock()) lock.releaseLock();
  }
}

function hasAdminSession_(data) {
  if (typeof data.sessionToken !== "string" || data.sessionToken.length !== 72 ||
      !isAdminDeviceAuthorized_(data.installationId)) return false;
  var properties = PropertiesService.getScriptProperties();
  var pin = properties.getProperty("ADMIN_PIN");
  var session = JSON.parse(properties.getProperty("admin_session_" + sha256_(data.installationId)) || "null");
  return Boolean(pin && session && session.expiresAt > Date.now() &&
    equalAdminValues_(session.pinHash, sha256_(pin)) &&
    equalAdminValues_(session.tokenHash, sha256_(data.sessionToken)));
}

function signOutAdmin_(data) {
  var lock = LockService.getScriptLock();
  try {
    lock.waitLock(10000);
    if (hasAdminSession_(data)) {
      PropertiesService.getScriptProperties().deleteProperty("admin_session_" + sha256_(data.installationId));
    }
    return createJsonResponse({ success: true });
  } finally {
    if (lock.hasLock()) lock.releaseLock();
  }
}

function adminSessionRequired_() {
  return createJsonResponse({ success: false, code: "ADMIN_SESSION_REQUIRED", message: "La sesión terminó. Vuelve a ingresar al panel." });
}

function isAdminDeviceAuthorized_(installationId) {
  var adminDevicesSheet = ordersSpreadsheet_()
    .getSheetByName("ADMIN_DEVICES");

  if (!installationId || !adminDevicesSheet || adminDevicesSheet.getLastRow() < 2) {
    return false;
  }

  var adminDeviceRows = adminDevicesSheet
    .getRange(2, 1, adminDevicesSheet.getLastRow() - 1, 3)
    .getValues();

  for (var deviceIndex = 0; deviceIndex < adminDeviceRows.length; deviceIndex++) {
    var storedInstallationId = String(adminDeviceRows[deviceIndex][0]);
    var activeValue = adminDeviceRows[deviceIndex][2];
    var isActive = activeValue === true ||
      String(activeValue).trim().toLowerCase() === "true";

    if (storedInstallationId === installationId && isActive) {
      return true;
    }
  }

  return false;
}


function isAllowedTransition_(currentStatus, newStatus) {
  var normalizedCurrentStatus = currentStatus === "ready"
    ? "ready_for_pickup"
    : currentStatus;
  var allowedTransitions = {
    pending_review: ["accepted"],
    accepted: ["preparing"],
    preparing: ["ready_for_pickup"],
    ready_for_pickup: ["delivered"]
  };

  return allowedTransitions[normalizedCurrentStatus] !== undefined &&
    allowedTransitions[normalizedCurrentStatus].indexOf(newStatus) !== -1;
}


function updateOrderStatus_(data) {
  if (!isAdminDeviceAuthorized_(data.installationId)) {
    return createJsonResponse({
      success: false,
      message: "Dispositivo no autorizado"
    });
  }

  var orderNumber = String(data.orderNumber || "").trim();
  var newStatus = String(data.newStatus || "").trim();
  if (!orderNumber) {
    return createJsonResponse({ success: false, message: "Debe indicar el número del pedido" });
  }
  var administrativeStatuses = [
    "accepted",
    "preparing",
    "ready_for_pickup",
    "delivered"
  ];
  if (administrativeStatuses.indexOf(newStatus) === -1) {
    return createJsonResponse({ success: false, message: "Transición de estado no permitida" });
  }

  var lock = LockService.getScriptLock();
  try {
    lock.waitLock(10000);
    var ordersSheet = ordersSpreadsheet_()
      .getSheetByName("Hoja 1");

    if (!ordersSheet) {
      return createJsonResponse({
        success: false,
        message: "No se encontró la hoja de pedidos"
      });
    }

    var lastRow = ordersSheet.getLastRow();
    if (lastRow < 2) {
      return createJsonResponse({ success: false, message: "No se encontró el pedido solicitado" });
    }

    var orderNumbers = ordersSheet.getRange(2, 1, lastRow - 1, 1).getValues();
    for (var index = orderNumbers.length - 1; index >= 0; index--) {
      if (String(orderNumbers[index][0]).trim() === orderNumber) {
        var sheetRow = index + 2;
        var currentStatus = String(ordersSheet.getRange(sheetRow, 8).getValue()).trim() ||
          "pending_review";
        if (ordersSheet.getRange(sheetRow, 12).getValue() === "transfer_whatsapp" &&
            (newStatus === "accepted" || newStatus === "preparing")) {
          return createJsonResponse({ success: false, message: "Verifica el comprobante y el abono para iniciar la preparación" });
        }
        if (!isAllowedTransition_(currentStatus, newStatus)) {
          return createJsonResponse({ success: false, message: "El pedido cambió de estado" });
        }

        if (newStatus === "accepted") {
          var acceptedPaymentsSheet = ordersSpreadsheet_().getSheetByName("PAYMENTS");
          var acceptedWebpayStatus = reconcileWebpayOrderLocked_(orderNumber, false);
          if ((!acceptedPaymentsSheet || !hasConfirmedPayment_(acceptedPaymentsSheet, orderNumber)) &&
              acceptedWebpayStatus !== "confirmed") {
            return createJsonResponse({
              success: false,
              message: "El pedido debe tener el pago confirmado antes de aceptarse"
            });
          }
        }

        if (newStatus === "delivered") {
          var paymentsSheet = ordersSpreadsheet_().getSheetByName("PAYMENTS");
          var deliveredWebpayStatus = reconcileWebpayOrderLocked_(orderNumber, false);
          if ((!paymentsSheet || !hasConfirmedPayment_(paymentsSheet, orderNumber)) &&
              deliveredWebpayStatus !== "confirmed") {
            return createJsonResponse({
              success: false,
              message: "El pedido debe estar pagado antes de marcarlo como entregado"
            });
          }
        }

        saveOrderStatus_(ordersSheet, sheetRow, newStatus);
        return createJsonResponse({
          success: true,
          orderNumber: orderNumber,
          status: newStatus
        });
      }
    }

    return createJsonResponse({ success: false, message: "No se encontró el pedido solicitado" });
  } catch (error) {
    return createJsonResponse({ success: false, message: error.toString() });
  } finally {
    if (lock.hasLock()) {
      lock.releaseLock();
    }
  }
}

function rejectOrder_(data) {
  if (!isAdminDeviceAuthorized_(data.installationId)) {
    return createJsonResponse({ success: false, message: "Dispositivo no autorizado" });
  }
  var orderNumber = String(data.orderNumber || "").trim();
  var reason = String(data.reason || "").trim();
  var detail = String(data.detail || "").trim();
  var allowedReasons = [
    "out_of_stock", "store_closed", "high_demand",
    "technical_issue", "invalid_order", "transfer_not_received", "other"
  ];
  if (!orderNumber) {
    return createJsonResponse({ success: false, message: "Debe indicar el número del pedido" });
  }
  if (allowedReasons.indexOf(reason) === -1) {
    return createJsonResponse({ success: false, message: "Motivo de rechazo no permitido" });
  }
  if (reason === "other" && (detail.length < 3 || detail.length > 120)) {
    return createJsonResponse({
      success: false,
      message: "El detalle debe tener entre 3 y 120 caracteres"
    });
  }
  if (reason !== "other") detail = "";

  var lock = LockService.getScriptLock();
  try {
    lock.waitLock(10000);
    var spreadsheet = ordersSpreadsheet_();
    var ordersSheet = spreadsheet.getSheetByName("Hoja 1");
    if (!ordersSheet) {
      return createJsonResponse({ success: false, message: "No se encontró la hoja de pedidos" });
    }
    var lastRow = ordersSheet.getLastRow();
    var orderNumbers = lastRow >= 2
      ? ordersSheet.getRange(2, 1, lastRow - 1, 1).getValues() : [];
    for (var index = orderNumbers.length - 1; index >= 0; index--) {
      if (String(orderNumbers[index][0]).trim() !== orderNumber) continue;
      var sheetRow = index + 2;
      var currentStatus = String(ordersSheet.getRange(sheetRow, 8).getValue()).trim() ||
        "pending_review";
      if (currentStatus !== "pending_review") {
        return createJsonResponse({ success: false, message: "El pedido cambió de estado" });
      }
      var paymentsSheet = spreadsheet.getSheetByName("PAYMENTS");
      if (!paymentsSheet) {
        return createJsonResponse({ success: false, message: "No se encontró la hoja de pagos" });
      }
      var rejectedWebpayStatus = reconcileWebpayOrderLocked_(orderNumber, true);
      if (hasConfirmedPayment_(paymentsSheet, orderNumber) || rejectedWebpayStatus === "confirmed") {
        return createJsonResponse({
          success: false,
          message: "El pedido tiene un pago confirmado y no puede rechazarse sin gestionar la devolución"
        });
      }
      if (rejectedWebpayStatus === "pending") {
        return createJsonResponse({ success: false, message: "El estado del pago Webpay aún no puede confirmarse" });
      }
      saveOrderStatus_(ordersSheet, sheetRow, "rejected", reason, detail);
      return createJsonResponse({
        success: true,
        orderNumber: orderNumber,
        status: "rejected",
        rejectionReason: reason,
        rejectionDetail: detail
      });
    }
    return createJsonResponse({ success: false, message: "No se encontró el pedido solicitado" });
  } catch (error) {
    return createJsonResponse({ success: false, message: error.toString() });
  } finally {
    if (lock.hasLock()) lock.releaseLock();
  }
}

function registerPayment_(data) {
  if (!isAdminDeviceAuthorized_(data.installationId)) {
    return createJsonResponse({ success: false, message: "Dispositivo no autorizado" });
  }
  var orderNumber = String(data.orderNumber || "").trim();
  var paymentMethod = String(data.paymentMethod || "").trim();
  if (!orderNumber) {
    return createJsonResponse({ success: false, message: "Debe indicar el número del pedido" });
  }
  if (["cash", "transfer"].indexOf(paymentMethod) === -1) {
    return createJsonResponse({ success: false, message: "Método de pago no permitido" });
  }

  var lock = LockService.getScriptLock();
  try {
    lock.waitLock(10000);
    var spreadsheet = ordersSpreadsheet_();
    var ordersSheet = spreadsheet.getSheetByName("Hoja 1");
    if (!ordersSheet) {
      return createJsonResponse({ success: false, message: "No se encontró la hoja de pedidos" });
    }
    var lastRow = ordersSheet.getLastRow();
    var orderRows = lastRow >= 2 ? ordersSheet.getRange(2, 1, lastRow - 1, 12).getValues() : [];
    var foundOrder = null;
    for (var index = orderRows.length - 1; index >= 0; index--) {
      if (String(orderRows[index][0]).trim() === orderNumber) {
        foundOrder = orderRows[index];
        break;
      }
    }
    if (!foundOrder) {
      return createJsonResponse({ success: false, message: "No se encontró el pedido solicitado" });
    }
    var paymentOrderStatus = String(foundOrder[7]).trim();
    if (foundOrder[11] === "transfer_whatsapp") {
      return createJsonResponse({ success: false, message: "Verifica el comprobante y el abono para confirmar la transferencia" });
    }
    if (paymentOrderStatus === "cancelled" || paymentOrderStatus === "rejected") {
      return createJsonResponse({ success: false, message: "No es posible registrar pago para este pedido" });
    }
    var amount = Number(foundOrder[4]) || 0;
    var paymentsSheet = spreadsheet.getSheetByName("PAYMENTS");
    if (!paymentsSheet) {
      return createJsonResponse({ success: false, message: "No se encontró la hoja de pagos" });
    }
    var existingWebpayStatus = reconcileWebpayOrderLocked_(orderNumber, true);
    if (hasConfirmedPayment_(paymentsSheet, orderNumber) || existingWebpayStatus === "confirmed") {
      return createJsonResponse({ success: false, message: "El pedido ya tiene un pago confirmado" });
    }
    if (existingWebpayStatus === "pending") {
      return createJsonResponse({ success: false, message: "El estado del pago Webpay aún no puede confirmarse" });
    }
    var paymentId = "PAY-" + Utilities.getUuid();
    var dateTime = Utilities.formatDate(new Date(), spreadsheet.getSpreadsheetTimeZone(), "yyyy-MM-dd HH:mm:ss");
    paymentsSheet.appendRow([
      paymentId, orderNumber, dateTime, paymentMethod, amount, "confirmed", data.installationId
    ]);
    return createJsonResponse({
      success: true,
      payment: {
        paymentId: paymentId,
        orderNumber: orderNumber,
        dateTime: dateTime,
        paymentMethod: paymentMethod,
        amount: amount,
        paymentStatus: "confirmed"
      }
    });
  } catch (error) {
    return createJsonResponse({ success: false, message: error.toString() });
  } finally {
    if (lock.hasLock()) lock.releaseLock();
  }
}

function reportTransfer_(data) {
  var orderNumber = String(data.orderNumber || "").trim();
  if (!orderNumber) {
    return createJsonResponse({ success: false, message: "Debe indicar el número del pedido" });
  }
  var lock = LockService.getScriptLock();
  try {
    lock.waitLock(10000);
    var spreadsheet = ordersSpreadsheet_();
    var ordersSheet = spreadsheet.getSheetByName("Hoja 1");
    if (!ordersSheet) return createJsonResponse({ success: false, message: "No se encontró la hoja de pedidos" });
    var lastRow = ordersSheet.getLastRow();
    var rows = lastRow >= 2 ? ordersSheet.getRange(2, 1, lastRow - 1, 12).getValues() : [];
    var order = null;
    for (var index = rows.length - 1; index >= 0; index--) {
      if (String(rows[index][0]).trim() === orderNumber) { order = rows[index]; break; }
    }
    if (!order) return createJsonResponse({ success: false, message: "No se encontró el pedido solicitado" });
    if (order[11] === "transfer_whatsapp") {
      return createJsonResponse({ success: false, message: "Envía el comprobante del pedido por WhatsApp" });
    }
    if (["rejected", "cancelled"].indexOf(String(order[7]).trim()) !== -1) {
      return createJsonResponse({ success: false, message: "No es posible informar pago para este pedido" });
    }
    var paymentsSheet = spreadsheet.getSheetByName("PAYMENTS");
    if (!paymentsSheet) return createJsonResponse({ success: false, message: "No se encontró la hoja de pagos" });
    var reportedWebpayStatus = reconcileWebpayOrderLocked_(orderNumber, true);
    if (reportedWebpayStatus === "confirmed") {
      return createJsonResponse({ success: false, message: "El pedido ya tiene un pago confirmado" });
    }
    if (reportedWebpayStatus === "pending") {
      return createJsonResponse({ success: false, message: "El estado del pago Webpay aún no puede confirmarse" });
    }
    var paymentRows = paymentsSheet.getLastRow() >= 2
      ? paymentsSheet.getRange(2, 1, paymentsSheet.getLastRow() - 1, 6).getValues() : [];
    for (var paymentIndex = 0; paymentIndex < paymentRows.length; paymentIndex++) {
      var sameOrder = String(paymentRows[paymentIndex][1]).trim() === orderNumber;
      var status = String(paymentRows[paymentIndex][5]).trim();
      if (sameOrder && ["reported", "confirmed"].indexOf(status) !== -1) {
        return createJsonResponse({ success: false, message: "El pedido ya tiene un pago informado o confirmado" });
      }
    }
    var paymentId = "PAY-" + Utilities.getUuid();
    var dateTime = Utilities.formatDate(new Date(), spreadsheet.getSpreadsheetTimeZone(), "yyyy-MM-dd HH:mm:ss");
    paymentsSheet.appendRow([paymentId, orderNumber, dateTime, "transfer", Number(order[4]) || 0, "reported", ""]);
    return createJsonResponse({ success: true, paymentStatus: "reported", orderNumber: orderNumber });
  } catch (error) {
    return createJsonResponse({ success: false, message: error.toString() });
  } finally {
    if (lock.hasLock()) lock.releaseLock();
  }
}

function confirmTransfer_(data) {
  if (!isAdminDeviceAuthorized_(data.installationId)) {
    return createJsonResponse({ success: false, message: "Dispositivo no autorizado" });
  }
  var orderNumber = String(data.orderNumber || "").trim();
  if (!orderNumber) return createJsonResponse({ success: false, message: "Debe indicar el número del pedido" });
  var reference = String(data.bankReference || "").trim().replace(/\s+/g, "").toUpperCase();
  var receivedAmount = Number(data.receivedAmount);
  if (data.proofReceived !== true || !/^[A-Z0-9][A-Z0-9._\/-]{0,79}$/.test(reference) ||
      !Number.isSafeInteger(receivedAmount) || receivedAmount <= 0) {
    return createJsonResponse({ success: false, message: "Registra el comprobante, la referencia y el monto del abono" });
  }
  // El prefijo conserva ceros a la izquierda y fuerza el almacenamiento como texto.
  var referenceKey = "REF-" + reference;
  var lock = LockService.getScriptLock();
  try {
    lock.waitLock(10000);
    var spreadsheet = ordersSpreadsheet_();
    var payments = spreadsheet.getSheetByName("PAYMENTS");
    var orders = spreadsheet.getSheetByName("Hoja 1");
    if (!payments || !orders) return createJsonResponse({ success: false, message: "No se encontró la hoja de pedidos o pagos" });
    var orderCount = orders.getLastRow() - 1;
    var orderRows = orderCount > 0 ? orders.getRange(2, 1, orderCount, 12).getValues() : [];
    var orderIndex = orderRows.findIndex(function(row) { return String(row[0]).trim() === orderNumber; });
    if (orderIndex === -1) return createJsonResponse({ success: false, message: "No se encontró el pedido solicitado" });
    var order = orderRows[orderIndex];
    var status = String(order[7] || "pending_review").trim();
    if (status !== "pending_review" && status !== "preparing") {
      return createJsonResponse({ success: false, message: "El pedido cambió de estado" });
    }
    if (Number(order[4]) !== receivedAmount) {
      return createJsonResponse({ success: false, message: "El monto abonado debe coincidir con el total del pedido" });
    }
    if (order[11] !== "transfer_whatsapp") {
      var webpayStatus = reconcileWebpayOrderLocked_(orderNumber, true);
      if (webpayStatus === "pending" || webpayStatus === "confirmed") {
        return createJsonResponse({ success: false, message: "El pedido tiene un pago Webpay activo o confirmado" });
      }
    }
    var paymentCount = payments.getLastRow() - 1;
    var rows = paymentCount > 0 ? payments.getRange(2, 1, paymentCount, 8).getValues() : [];
    var verifiedPayment = null;
    for (var index = 0; index < rows.length; index++) {
      var payment = rows[index];
      if (String(payment[5]).trim() !== "confirmed") continue;
      var sameOrder = String(payment[1]).trim() === orderNumber;
      var sameReference = payment[7] === referenceKey && String(payment[3]).trim() === "transfer";
      if (!sameOrder && sameReference) {
        return createJsonResponse({ success: false, message: "La referencia bancaria ya se utilizó en otro pedido" });
      }
      if (sameOrder && (!sameReference || Number(payment[4]) !== receivedAmount)) {
        return createJsonResponse({ success: false, message: "El pedido ya tiene un pago confirmado con otros datos" });
      }
      if (sameOrder && sameReference) verifiedPayment = payment;
    }
    if (!verifiedPayment) {
      if (status !== "pending_review") return createJsonResponse({ success: false, message: "El pedido cambió de estado" });
      verifiedPayment = [
        "PAY-" + Utilities.getUuid(), orderNumber,
        Utilities.formatDate(new Date(), spreadsheet.getSpreadsheetTimeZone(), "yyyy-MM-dd HH:mm:ss"),
        "transfer", receivedAmount, "confirmed", data.installationId, referenceKey
      ];
      payments.appendRow(verifiedPayment);
      SpreadsheetApp.flush();
    }
    // Si falla la escritura del estado, el mismo abono permite reintentar sin crear otro pago.
    if (status !== "preparing") {
      saveOrderStatus_(orders, orderIndex + 2, "preparing");
      SpreadsheetApp.flush();
    }
    return createJsonResponse({
      success: true, status: "preparing", payment: {
        paymentId: String(verifiedPayment[0]), orderNumber: orderNumber,
        dateTime: String(verifiedPayment[2]), paymentMethod: "transfer",
        amount: receivedAmount, paymentStatus: "confirmed"
      }
    });
  } catch (error) {
    return createJsonResponse({ success: false, message: error.toString() });
  } finally {
    if (lock.hasLock()) lock.releaseLock();
  }
}

function saveOrderStatus_(sheet, row, status, reason, detail) {
  var range = sheet.getRange(row, 8, 1, 7);
  var values = range.getValues()[0];
  values[0] = status;
  if (reason !== undefined) {
    values[2] = reason;
    values[3] = detail;
  }
  if (values[1]) {
    var queue = JSON.parse(values[6] || "[]");
    queue.push({ id: Utilities.getUuid(), status: status, attempts: 0, retryAt: 0 });
    values[6] = JSON.stringify(queue);
  }
  // La escritura del estado y el aviso pendiente son una sola operación.
  if (values[3]) values[3] = sheetLiteral_(String(values[3]));
  range.setValues([values.map(function(value) { return value == null ? "" : value; })]);
  SpreadsheetApp.flush();
}

function hasConfirmedPayment_(paymentsSheet, orderNumber) {
  if (paymentsSheet.getLastRow() < 2) return false;
  var rows = paymentsSheet.getRange(2, 2, paymentsSheet.getLastRow() - 1, 5).getValues();
  for (var index = 0; index < rows.length; index++) {
    if (String(rows[index][0]).trim() === orderNumber && String(rows[index][4]).trim() === "confirmed") {
      return true;
    }
  }
  return false;
}

function getLatestPaymentsMap_() {
  var sheet = ordersSpreadsheet_().getSheetByName("PAYMENTS");
  var result = createSafeMap_();
  if (!sheet || sheet.getLastRow() < 2) return result;
  var rows = sheet.getRange(2, 1, sheet.getLastRow() - 1, 6).getValues();
  for (var index = 0; index < rows.length; index++) {
    var orderNumber = String(rows[index][1]).trim();
    var paymentStatus = String(rows[index][5]).trim();
    if (["pending", "reported", "confirmed", "failed", "cancelled"].indexOf(paymentStatus) !== -1) {
      var candidate = {
        paymentMethod: String(rows[index][3]),
        amount: Number(rows[index][4]) || 0,
        paymentStatus: paymentStatus,
        timestamp: paymentTimestampValue_(rows[index][2])
      };
      var current = result[orderNumber];
      if (!current || shouldPreferPayment_(candidate, current)) result[orderNumber] = candidate;
    }
  }
  return result;
}

function createSafeMap_() {
  return Object.create(null);
}

function shouldPreferPayment_(candidate, current) {
  if (candidate.paymentStatus === "confirmed" && current.paymentStatus !== "confirmed") return true;
  if (current.paymentStatus === "confirmed" && candidate.paymentStatus !== "confirmed") return false;
  return candidate.timestamp >= current.timestamp;
}

function paymentTimestampValue_(value) {
  if (value instanceof Date) return value.getTime();
  var text = String(value || "").trim();
  if (!text) return 0;
  var parsed = Date.parse(text.replace(" ", "T") + (/Z$|[+-]\d\d:?\d\d$/.test(text) ? "" : "Z"));
  return isNaN(parsed) ? 0 : parsed;
}

function salesRange_(period, offset) {
  if (!Number.isInteger(offset) || offset > 0 || offset < -3650) throw new Error("Período inválido");
  var today = new Date(localDate_("yyyy-MM-dd") + "T00:00:00Z");
  var start = new Date(today.getTime());
  var end = new Date(today.getTime());
  if (period === "day") {
    start.setUTCDate(today.getUTCDate() + offset);
    end = start;
  } else if (period === "week") {
    start.setUTCDate(today.getUTCDate() - (today.getUTCDay() + 6) % 7 + 7 * offset);
    if (offset < 0) end = new Date(start.getTime() + 6 * 86400000);
  } else if (period === "month") {
    start.setUTCDate(1);
    start.setUTCMonth(start.getUTCMonth() + offset);
    if (offset < 0) end = new Date(Date.UTC(start.getUTCFullYear(), start.getUTCMonth() + 1, 0));
  } else {
    throw new Error("Período inválido");
  }
  return { start: start.toISOString().slice(0, 10), end: end.toISOString().slice(0, 10) };
}

function salesReport_(period, offset) {
  var dates = salesRange_(period, offset);
  var book = ordersSpreadsheet_();
  var zone = book.getSpreadsheetTimeZone();
  var sheet = book.getSheetByName("PAYMENTS");
  var orders = book.getSheetByName("Hoja 1");
  var products = createSafeMap_();
  if (orders.getLastRow() > 1) {
    orders.getRange(2, 1, orders.getLastRow() - 1, 3).getValues().forEach(function(row) {
      products[String(row[0]).trim()] = String(row[2] || "");
    });
  }
  var totals = { count: 0, amount: 0, transfer: 0, cash: 0, webpay: 0 };
  var productCounts = createSafeMap_();
  var sales = [];
  var rows = sheet.getLastRow() > 1 ? sheet.getRange(2, 1, sheet.getLastRow() - 1, 6).getValues() : [];
  rows.forEach(function(row) {
    if (String(row[5]).trim() !== "confirmed") return;
    var date = row[2] instanceof Date ? Utilities.formatDate(row[2], zone, "yyyy-MM-dd HH:mm:ss") : String(row[2]);
    var day = date.slice(0, 10);
    if (day < dates.start || day > dates.end) return;
    var method = String(row[3]).trim();
    var number = String(row[1]).trim();
    var amount = Number(row[4]) || 0;
    totals.count++;
    totals.amount += amount;
    if (["transfer", "cash", "webpay"].indexOf(method) >= 0) totals[method] += amount;
    var description = products[number] || "";
    description.split(" | ").forEach(function(line) {
      var item = line.match(/^(.+?) x(\d+)(?:\s|$)/);
      if (item) productCounts[item[1]] = (productCounts[item[1]] || 0) + Number(item[2]);
    });
    sales.push({ number: number, date: date, method: method, amount: amount, products: description });
  });
  sales.sort(function(a, b) { return b.date.localeCompare(a.date); });
  var report = {
    start: dates.start, end: dates.end, totals: totals, products: productCounts,
    sales: sales, revision: sha256_(JSON.stringify([dates, sales])), closedAt: ""
  };
  if (period === "day") {
    var closures = book.getSheetByName("CIERRES_CAJA");
    if (closures && closures.getLastRow() > 1) {
      var history = closures.getRange(2, 1, closures.getLastRow() - 1, 3).getValues();
      for (var i = history.length - 1; i >= 0; i--) {
        if (history[i][0] !== "D-" + dates.start) continue;
        if (history[i][1] === report.revision) report.closedAt = String(history[i][2]);
        else report.previousClose = true;
        break;
      }
    }
  }
  return report;
}

// Record a snapshot. Late payments require another explicit close, never a reset of sales.
function closeCash_(data) {
  var lock = LockService.getScriptLock();
  try {
    lock.waitLock(10000);
    if (!hasAdminSession_(data)) return adminSessionRequired_();
    var report = salesReport_("day", 0);
    if (report.revision !== data.revision) {
      return createJsonResponse({success: false, message: "Cambió la caja. Actualiza y revisa los montos."});
    }
    if (!report.closedAt) {
      var book = ordersSpreadsheet_();
      var sheet = book.getSheetByName("CIERRES_CAJA") || book.insertSheet("CIERRES_CAJA");
      if (sheet.getLastRow() === 0) {
        sheet.appendRow(["dia", "revision", "cierre", "pagos", "total", "transferencia", "efectivo", "webpay", "dispositivo"]);
      }
      var totals = report.totals;
      report.closedAt = localDate_("yyyy-MM-dd HH:mm:ss");
      sheet.appendRow(["D-" + report.start, report.revision, sheetLiteral_(report.closedAt), totals.count,
        totals.amount, totals.transfer, totals.cash, totals.webpay, sheetLiteral_(data.installationId)]);
      SpreadsheetApp.flush();
    }
    return createJsonResponse({ success: true, report: report });
  } finally {
    if (lock.hasLock()) lock.releaseLock();
  }
}

function listPayments_() {
  var spreadsheet = ordersSpreadsheet_();
  var sheet = spreadsheet.getSheetByName("PAYMENTS");
  if (!sheet) {
    return createJsonResponse({ success: false, message: "No se encontró la hoja de pagos" });
  }
  var payments = [];
  var todayTotals = { count: 0, amount: 0, cash: 0, transfer: 0, webpay: 0 };
  if (sheet.getLastRow() >= 2) {
    var rows = sheet.getRange(2, 1, sheet.getLastRow() - 1, 6).getValues();
    var timeZone = spreadsheet.getSpreadsheetTimeZone();
    var today = Utilities.formatDate(new Date(), timeZone, "yyyy-MM-dd");
    var eligibleRows = [];
    for (var index = 0; index < rows.length; index++) {
      var paymentStatus = String(rows[index][5]).trim();
      if (["reported", "confirmed"].indexOf(paymentStatus) === -1) continue;
      var date = rows[index][2] instanceof Date
        ? Utilities.formatDate(rows[index][2], timeZone, "yyyy-MM-dd HH:mm:ss") : String(rows[index][2]);
      var isToday = date.indexOf(today) === 0;
      var method = String(rows[index][3]).trim();
      var amount = Number(rows[index][4]) || 0;
      if (isToday && paymentStatus === "confirmed") {
        todayTotals.count++;
        todayTotals.amount += amount;
        if (["cash", "transfer", "webpay"].indexOf(method) !== -1) todayTotals[method] += amount;
      }
      eligibleRows.push({ values: rows[index], index: index, timestamp: paymentTimestampValue_(rows[index][2]) });
    }
    eligibleRows.sort(function(left, right) {
      return right.timestamp - left.timestamp || right.index - left.index;
    });
    for (var eligibleIndex = 0; eligibleIndex < eligibleRows.length && payments.length < 100; eligibleIndex++) {
      var paymentRow = eligibleRows[eligibleIndex].values;
      var formattedDateTime = paymentRow[2] instanceof Date
        ? Utilities.formatDate(paymentRow[2], timeZone, "yyyy-MM-dd HH:mm:ss") : String(paymentRow[2]);
      payments.push({
        paymentId: String(paymentRow[0]),
        orderNumber: String(paymentRow[1]),
        dateTime: formattedDateTime,
        paymentMethod: String(paymentRow[3]),
        amount: Number(paymentRow[4]) || 0,
        paymentStatus: String(paymentRow[5]).trim(),
        isToday: formattedDateTime.indexOf(today) === 0
      });
    }
  }
  return createJsonResponse({ success: true, payments: payments, todayTotals: todayTotals });
}


function createJsonResponse(data) {
  return ContentService
    .createTextOutput(JSON.stringify(data))
    .setMimeType(ContentService.MimeType.JSON);
}

// Webpay Plus REST, exclusivamente ambiente de integración.
var WEBPAY_API_BASE_ = "https://webpay3gint.transbank.cl/rswebpaytransaction/api/webpay/v1.2/transactions";
var WEBPAY_SHEET_ = "WEBPAY_TRANSACTIONS";

function createWebpayTransaction_(data) {
  var orderNumber = String(data.orderNumber || "").trim();
  if (!orderNumber || orderNumber.length > 64) {
    return createJsonResponse({ success: false, message: "Debe indicar un pedido válido" });
  }
  var lock = LockService.getScriptLock();
  try {
    lock.waitLock(10000);
    var spreadsheet = ordersSpreadsheet_();
    var ordersSheet = spreadsheet.getSheetByName("Hoja 1");
    var paymentsSheet = spreadsheet.getSheetByName("PAYMENTS");
    var transactionsSheet = spreadsheet.getSheetByName(WEBPAY_SHEET_);
    if (!ordersSheet || !paymentsSheet || !transactionsSheet) {
      return createJsonResponse({ success: false, message: "La configuración de pagos está incompleta" });
    }
    var order = findOrderForWebpay_(ordersSheet, orderNumber);
    if (!order) return createJsonResponse({ success: false, message: "No se encontró el pedido solicitado" });
    if (order.status !== "pending_review") {
      return createJsonResponse({ success: false, message: "El pedido no está disponible para pago Webpay" });
    }
    if (!(order.amount > 0)) return createJsonResponse({ success: false, message: "El pedido no tiene un monto válido" });
    var existingWebpayStatus = reconcileWebpayOrderLocked_(orderNumber, false);
    if (hasConfirmedPayment_(paymentsSheet, orderNumber) || existingWebpayStatus === "confirmed") {
      return createJsonResponse({ success: false, message: "El pedido ya tiene un pago confirmado" });
    }
    if (hasActiveWebpay_(transactionsSheet, orderNumber)) {
      return createJsonResponse({ success: false, message: "El pedido ya tiene un pago Webpay en curso" });
    }

    var config = getWebpayConfig_();
    var suffix = Utilities.getUuid().replace(/-/g, "").substring(0, 8);
    var cleanOrder = orderNumber.replace(/[^A-Za-z0-9_-]/g, "").substring(0, 16);
    var buyOrder = (cleanOrder + "-" + suffix).substring(0, 26);
    var sessionId = ("WP-" + Utilities.getUuid().replace(/-/g, "")).substring(0, 61);
    var request = {
      buy_order: buyOrder,
      session_id: sessionId,
      amount: order.amount,
      return_url: config.returnUrl
    };
    var response = webpayFetch_(WEBPAY_API_BASE_, "post", request, config);
    if (response.code !== 200 || !response.body.token || !response.body.url) {
      return createJsonResponse({ success: false, message: "No fue posible iniciar el pago" });
    }

    var paymentId = "PAY-" + Utilities.getUuid();
    var now = webpayTimestamp_(spreadsheet);
    paymentsSheet.appendRow([paymentId, orderNumber, now, "webpay", order.amount, "pending", ""]);
    transactionsSheet.appendRow([
      "WPT-" + Utilities.getUuid(), orderNumber, paymentId, buyOrder, sessionId,
      response.body.token, "pending", now, now, response.body.url, order.amount
    ]);
    var separator = config.appUrl.indexOf("?") === -1 ? "?" : "&";
    return createJsonResponse({
      success: true,
      token: response.body.token,
      url: response.body.url,
      redirectUrl: config.appUrl + separator + "action=openWebpay&token=" + encodeURIComponent(response.body.token)
    });
  } catch (error) {
    return createJsonResponse({ success: false, message: "No fue posible iniciar el pago" });
  } finally {
    if (lock.hasLock()) lock.releaseLock();
  }
}

function findOrderForWebpay_(sheet, orderNumber) {
  var lastRow = sheet.getLastRow();
  if (lastRow < 2) return null;
  var rows = sheet.getRange(2, 1, lastRow - 1, 8).getValues();
  for (var index = rows.length - 1; index >= 0; index--) {
    if (String(rows[index][0]).trim() === orderNumber) {
      return { amount: Number(rows[index][4]) || 0, status: String(rows[index][7]).trim() || "pending_review" };
    }
  }
  return null;
}

function hasActiveWebpay_(sheet, orderNumber) {
  if (sheet.getLastRow() < 2) return false;
  var rows = sheet.getRange(2, 1, sheet.getLastRow() - 1, 7).getValues();
  for (var index = rows.length - 1; index >= 0; index--) {
    if (String(rows[index][1]).trim() === orderNumber && String(rows[index][6]).trim() === "pending") return true;
  }
  return false;
}

function getWebpayConfig_() {
  var properties = PropertiesService.getScriptProperties();
  var environment = String(properties.getProperty("TRANSBANK_ENVIRONMENT") || "").toLowerCase();
  var commerceCode = properties.getProperty("TRANSBANK_COMMERCE_CODE");
  var apiKey = properties.getProperty("TRANSBANK_API_KEY");
  var returnUrl = properties.getProperty("WEBPAY_RETURN_URL");
  var appUrl = properties.getProperty("WEBPAY_APP_URL");
  if (environment !== "integration" || !commerceCode || !apiKey ||
      !returnUrl || !/^https:\/\//.test(returnUrl) || !appUrl || !/^https:\/\//.test(appUrl)) {
    throw new Error("Webpay integration is not configured");
  }
  return { commerceCode: commerceCode, apiKey: apiKey, returnUrl: returnUrl, appUrl: appUrl };
}

function webpayFetch_(url, method, payload, config) {
  var options = {
    method: method,
    muteHttpExceptions: true,
    headers: { "Tbk-Api-Key-Id": config.commerceCode, "Tbk-Api-Key-Secret": config.apiKey },
    contentType: "application/json"
  };
  if (payload !== null) options.payload = JSON.stringify(payload);
  var response = UrlFetchApp.fetch(url, options);
  var body = {};
  try { body = JSON.parse(response.getContentText()); } catch (ignored) {}
  return { code: response.getResponseCode(), body: body };
}

function openWebpayForm_(token) {
  var transaction = findWebpayByToken_(String(token || ""));
  if (!transaction || transaction.status !== "pending") return webpayResultPage_("No fue posible iniciar el pago");
  var config = getWebpayConfig_();
  var status = webpayFetch_(WEBPAY_API_BASE_ + "/" + encodeURIComponent(token), "get", null, config);
  if (status.code !== 200 || status.body.status !== "INITIALIZED") {
    return webpayResultPage_("No fue posible iniciar el pago");
  }
  var createUrl = transaction.formUrl;
  return HtmlService.createHtmlOutput(
    "<!doctype html><html><body><p>Redirigiendo a Webpay…</p><form id='webpay' method='post' action='" +
    escapeHtml_(createUrl) + "'><input type='hidden' name='token_ws' value='" + escapeHtml_(token) +
    "'></form><script>document.getElementById('webpay').submit();</script></body></html>"
  ).setTitle("Webpay");
}

function handleWebpayReturn_(parameters) {
  var token = String(parameters.token_ws || parameters.TBK_TOKEN || "").trim();
  if (!parameters.token_ws) {
    var cancellationStatus = cancelWebpayTransaction_(token);
    if (!cancellationStatus) return webpayResultPage_("No fue posible confirmar el pago");
    return webpayResultPage_(cancellationStatus === "confirmed" ? "Pago realizado correctamente" : "Pago cancelado");
  }
  var result = commitWebpayTransaction_(token);
  return webpayResultPage_(result ? "Pago realizado correctamente" : "No fue posible confirmar el pago");
}

function processWebpayCallback_(data) {
  var expectedSecret = PropertiesService.getScriptProperties().getProperty("WEBPAY_CALLBACK_SECRET");
  if (!expectedSecret || !webpaySecretsEqual_(String(data.callbackSecret || ""), expectedSecret)) {
    return createJsonResponse({ success: false, message: "Callback no autorizado" });
  }

  var tokenWs = String(data.tokenWs || "").trim();
  var tbkToken = String(data.tbkToken || "").trim();
  var token = tokenWs || tbkToken;
  if (!token) return createJsonResponse({ success: false, message: "Callback Webpay inválido" });

  var transaction = findWebpayByToken_(token);
  if (!transaction) return createJsonResponse({ success: false, message: "Transacción Webpay no encontrada" });

  if (tokenWs) {
    commitWebpayTransaction_(token);
  } else {
    cancelWebpayTransaction_(token);
  }

  transaction = findWebpayByToken_(token);
  if (!transaction) return createJsonResponse({ success: false, message: "Transacción Webpay no encontrada" });
  var effectiveStatus = reconcileWebpayOrder_(transaction.orderNumber, false) || transaction.status || "pending";
  return createJsonResponse({
    success: true,
    orderNumber: transaction.orderNumber,
    paymentStatus: effectiveStatus
  });
}

function webpaySecretsEqual_(provided, expected) {
  provided = String(provided || "");
  expected = String(expected || "");
  var mismatch = provided.length ^ expected.length;
  var length = Math.max(provided.length, expected.length);
  for (var index = 0; index < length; index++) {
    mismatch |= (provided.charCodeAt(index) || 0) ^ (expected.charCodeAt(index) || 0);
  }
  return mismatch === 0;
}

function commitWebpayTransaction_(token) {
  return withWebpayLock_(function() {
    return commitWebpayTransactionLocked_(token);
  });
}

// Este helper siempre se invoca con ScriptLock adquirido. Separarlo evita que
// callbacks y reconciliaciones intenten adquirir recursivamente el mismo lock.
function commitWebpayTransactionLocked_(token) {
  var transaction = findWebpayByToken_(token);
  if (!transaction) return false;
  if (reconcileWebpayOrderLocked_(transaction.orderNumber, false) === "confirmed") return true;
  transaction = findWebpayByToken_(token);
  var localStatus = synchronizeWebpayTransaction_(transaction, transaction.status);
  if (localStatus === "confirmed") return true;
  if (localStatus !== "pending") return false;
  try {
    var config = getWebpayConfig_();
    var response = webpayFetch_(WEBPAY_API_BASE_ + "/" + encodeURIComponent(token), "put", {}, config);
    var body = response.body;
    if (response.code === 200 && applyAuthorizedWebpayResponseLocked_(transaction, body)) return true;
    // Solo una respuesta definitiva puede cerrar como failed. Un error 5xx o
    // de transporte puede ocultar un commit aceptado y debe reconciliarse.
    if (response.code === 200 ||
        ["FAILED", "REVERSED", "NULLIFIED"].indexOf(String(body.status || "")) !== -1) {
      updateWebpayResult_(transaction, "failed");
    }
    return false;
  } catch (error) {
    // Commit ambiguo: se conserva pending para resolverlo mediante status GET.
    return false;
  }
}

function applyAuthorizedWebpayResponseLocked_(transaction, body, context) {
  var authorizedAmount = Number(body.amount) || 0;
  var amountMatches = transaction.amount > 0
    ? authorizedAmount === transaction.amount : authorizedAmount > 0;
  var valid = body.status === "AUTHORIZED" && Number(body.response_code) === 0 && amountMatches &&
    String(body.buy_order) === transaction.buyOrder && String(body.session_id) === transaction.sessionId &&
    String(body.authorization_code || "") !== "" && String(body.payment_type_code || "") !== "";
  if (!valid) return false;
  if (transaction.amount !== authorizedAmount) {
    transaction.sheet.getRange(transaction.row, 11).setValue(authorizedAmount);
    transaction.amount = authorizedAmount;
  }
  synchronizeWebpayTransaction_(transaction, "confirmed", context);
  return true;
}

function cancelWebpayTransaction_(token) {
  var result = withWebpayLock_(function() {
    // La búsqueda deliberadamente ocurre después de adquirir el lock. Así no
    // se usa una lectura pending obsoleta frente a un commit concurrente.
    var context = buildWebpayReconciliationContext_();
    var transaction = context.transactionsByToken[token] || null;
    if (!transaction) return null;
    var effectiveStatus = synchronizeWebpayTransaction_(transaction, transaction.status, context);
    if (effectiveStatus === "confirmed") {
      clearWebpayCancellationRequest_(transaction, context);
      return "confirmed";
    }
    if (effectiveStatus !== "failed" && effectiveStatus !== "cancelled") {
      effectiveStatus = synchronizeWebpayTransaction_(transaction, "cancelled", context);
    }
    clearWebpayCancellationRequest_(transaction, context);
    return effectiveStatus;
  });
  if (result !== null) return result;
  return recordWebpayCancellationRequest_(token) ? "pending" : null;
}

function recordWebpayCancellationRequest_(token) {
  var transaction = findWebpayByToken_(token);
  if (!transaction) return false;
  var tokenCell = transaction.sheet.getRange(transaction.row, 6);
  if (String(tokenCell.getNote() || "") !== "webpay_cancel_requested") {
    tokenCell.setNote("webpay_cancel_requested");
  }
  return true;
}

function withWebpayLock_(operation) {
  var lock = LockService.getScriptLock();
  var acquired = false;
  try {
    for (var attempt = 0; attempt < 2 && !acquired; attempt++) {
      try {
        lock.waitLock(10000);
        acquired = true;
      } catch (lockTimeout) {}
    }
    // Reintento acotado: evita perder callbacks por contención transitoria sin
    // crear esperas ilimitadas. Si persiste, pending permite reconciliar luego.
    if (!acquired) return null;
    return operation();
  } finally {
    if (acquired && lock.hasLock()) lock.releaseLock();
  }
}

function reconcileWebpayTransaction_(transactionOrToken) {
  var token = typeof transactionOrToken === "string"
    ? transactionOrToken : String((transactionOrToken && transactionOrToken.token) || "");
  return withWebpayLock_(function() {
    return reconcileWebpayTransactionLocked_(token, true);
  });
}

function reconcileWebpayTransactionLocked_(token, allowRemote, context) {
  context = context || buildWebpayReconciliationContext_();
  var transaction = context.transactionsByToken[token] || null;
  if (!transaction) return null;
  transaction.status = synchronizeWebpayTransaction_(transaction, transaction.status, context);
  if (transaction.cancellationRequested) {
    if (transaction.status !== "confirmed") {
      transaction.status = synchronizeWebpayTransaction_(transaction, "cancelled", context);
    }
    clearWebpayCancellationRequest_(transaction, context);
    return transaction;
  }
  var needsAmountRecovery = transaction.status === "confirmed" && !transaction.paymentFound &&
    !(transaction.amount > 0);
  if ((transaction.status !== "pending" && !needsAmountRecovery) || !allowRemote) return transaction;
  try {
    var response = webpayFetch_(WEBPAY_API_BASE_ + "/" + encodeURIComponent(token), "get", null, getWebpayConfig_());
    if (response.code === 200 && response.body.status === "AUTHORIZED") {
      applyAuthorizedWebpayResponseLocked_(transaction, response.body, context);
    } else if (response.code === 200 && ["FAILED", "REVERSED", "NULLIFIED"].indexOf(response.body.status) !== -1) {
      // Una confirmación local nunca se degrada aunque el status remoto ya no
      // conserve todos los datos históricos necesarios para reconstruirla.
      if (transaction.status !== "confirmed") synchronizeWebpayTransaction_(transaction, "failed", context);
    }
  } catch (ignored) {}
  return context.transactionsByToken[token] || transaction;
}

function clearWebpayCancellationRequest_(transaction, context) {
  if (transaction.cancellationRequested) {
    transaction.sheet.getRange(transaction.row, 6).clearNote();
  }
  transaction.cancellationRequested = false;
}

function reconcileWebpayOrder_(orderNumber, allowRemote) {
  return withWebpayLock_(function() {
    return reconcileWebpayOrderLocked_(orderNumber, allowRemote);
  });
}

function reconcileWebpayOrderLocked_(orderNumber, allowRemote, context) {
  context = context || buildWebpayReconciliationContext_();
  var transactions = context.transactionsByOrder[orderNumber] || [];
  var confirmed = false;
  var newest = null;
  var newestPending = null;
  var amountRecoveryCandidate = null;
  for (var index = 0; index < transactions.length; index++) {
    var transaction = reconcileWebpayTransactionLocked_(transactions[index].token, false, context);
    if (!transaction) continue;
    if (transaction.status === "confirmed") confirmed = true;
    if (transaction.status === "confirmed" && !transaction.paymentFound && !(transaction.amount > 0) &&
        (!amountRecoveryCandidate || webpayTransactionIsNewer_(transaction, amountRecoveryCandidate))) {
      amountRecoveryCandidate = transaction;
    }
    if (!newest || webpayTransactionIsNewer_(transaction, newest)) newest = transaction;
    if (transaction.status === "pending" &&
        (!newestPending || webpayTransactionIsNewer_(transaction, newestPending))) newestPending = transaction;
  }
  // Una confirmación de cualquier intento hace innecesaria toda consulta o
  // commit de intentos posteriores fallidos/pending.
  if (confirmed) {
    if (allowRemote && amountRecoveryCandidate) {
      reconcileWebpayTransactionLocked_(amountRecoveryCandidate.token, true, context);
    }
    return "confirmed";
  }
  if (allowRemote && newestPending) {
    newestPending = reconcileWebpayTransactionLocked_(newestPending.token, true, context);
    if (newestPending && newestPending.status === "confirmed") return "confirmed";
    if (newestPending && (!newest || newest.token === newestPending.token ||
        webpayTransactionIsNewer_(newestPending, newest))) newest = newestPending;
  }
  return newest ? newest.status : null;
}

function reconcileWebpayOrdersForRead_(orderNumbers) {
  return withWebpayLock_(function() {
    var context = buildWebpayReconciliationContext_();
    var result = createSafeMap_();
    // La reparación financiera local cubre todas las transacciones, incluso si
    // el pedido quedó fuera de la ventana visual de 50 elementos.
    for (var orderNumber in context.transactionsByOrder) {
      reconcileWebpayOrderLocked_(orderNumber, false, context);
    }
    for (var index = 0; index < orderNumbers.length; index++) {
      result[orderNumbers[index]] = effectiveWebpayOrderStatusFromContext_(orderNumbers[index], context);
    }
    return result;
  }) || {};
}

function effectiveWebpayOrderStatusFromContext_(orderNumber, context) {
  var transactions = context.transactionsByOrder[orderNumber] || [];
  var newest = null;
  for (var index = 0; index < transactions.length; index++) {
    if (transactions[index].status === "confirmed") return "confirmed";
    if (!newest || webpayTransactionIsNewer_(transactions[index], newest)) newest = transactions[index];
  }
  return newest ? newest.status : null;
}

function getWebpayStatus_(orderNumber) {
  orderNumber = String(orderNumber || "").trim();
  var status = reconcileWebpayOrder_(orderNumber, true);
  if (!status) return createJsonResponse({ success: false, message: "No se encontró el pago Webpay" });
  return createJsonResponse({ success: true, orderNumber: orderNumber, paymentStatus: status });
}

function buildWebpayReconciliationContext_() {
  var spreadsheet = ordersSpreadsheet_();
  var transactionsSheet = spreadsheet.getSheetByName(WEBPAY_SHEET_);
  var paymentsSheet = spreadsheet.getSheetByName("PAYMENTS");
  var paymentRows = paymentsSheet && paymentsSheet.getLastRow() >= 2
    ? paymentsSheet.getRange(2, 1, paymentsSheet.getLastRow() - 1, 7).getValues() : [];
  var paymentsById = createSafeMap_();
  for (var paymentIndex = 0; paymentIndex < paymentRows.length; paymentIndex++) {
    paymentsById[String(paymentRows[paymentIndex][0])] = {
      row: paymentIndex + 2,
      values: paymentRows[paymentIndex]
    };
  }
  var context = {
    spreadsheet: spreadsheet,
    transactionsSheet: transactionsSheet,
    paymentsSheet: paymentsSheet,
    paymentsById: paymentsById,
    transactionsByToken: createSafeMap_(),
    transactionsByOrder: createSafeMap_()
  };
  var transactionRows = transactionsSheet && transactionsSheet.getLastRow() >= 2
    ? transactionsSheet.getRange(2, 1, transactionsSheet.getLastRow() - 1, 11).getValues() : [];
  var cancellationNotes = transactionsSheet && transactionsSheet.getLastRow() >= 2
    ? transactionsSheet.getRange(2, 6, transactionsSheet.getLastRow() - 1, 1).getNotes() : [];
  for (var transactionIndex = 0; transactionIndex < transactionRows.length; transactionIndex++) {
    var row = transactionRows[transactionIndex];
    var payment = paymentsById[String(row[2])] || null;
    var transaction = {
      sheet: transactionsSheet, row: transactionIndex + 2, orderNumber: String(row[1]),
      paymentId: String(row[2]), buyOrder: String(row[3]), sessionId: String(row[4]),
      token: String(row[5]), status: String(row[6]), createdAt: row[7], updatedAt: row[8],
      formUrl: String(row[9]), amount: Number(row[10]) || (payment ? Number(payment.values[4]) || 0 : 0),
      paymentFound: !!payment,
      cancellationRequested: String((cancellationNotes[transactionIndex] || [""])[0]) ===
        "webpay_cancel_requested"
    };
    context.transactionsByToken[transaction.token] = transaction;
    if (!context.transactionsByOrder[transaction.orderNumber]) context.transactionsByOrder[transaction.orderNumber] = [];
    context.transactionsByOrder[transaction.orderNumber].push(transaction);
  }
  return context;
}

function findWebpayByToken_(token) {
  if (!token) return null;
  var sheet = ordersSpreadsheet_().getSheetByName(WEBPAY_SHEET_);
  if (!sheet || sheet.getLastRow() < 2) return null;
  var rows = sheet.getRange(2, 1, sheet.getLastRow() - 1, 11).getValues();
  for (var index = rows.length - 1; index >= 0; index--) {
    if (String(rows[index][5]) === token) return webpayRow_(sheet, index + 2, rows[index]);
  }
  return null;
}

function findLatestWebpayByOrder_(orderNumber) {
  var transactions = findWebpayByOrder_(orderNumber);
  var latest = null;
  for (var index = 0; index < transactions.length; index++) {
    if (!latest || webpayTransactionIsNewer_(transactions[index], latest)) latest = transactions[index];
  }
  return latest;
}

function findWebpayByOrder_(orderNumber) {
  var sheet = ordersSpreadsheet_().getSheetByName(WEBPAY_SHEET_);
  if (!sheet || sheet.getLastRow() < 2) return [];
  var rows = sheet.getRange(2, 1, sheet.getLastRow() - 1, 11).getValues();
  var result = [];
  for (var index = 0; index < rows.length; index++) {
    if (String(rows[index][1]).trim() === orderNumber) result.push(webpayRow_(sheet, index + 2, rows[index]));
  }
  return result;
}

function webpayTransactionIsNewer_(candidate, current) {
  var candidateTime = paymentTimestampValue_(candidate.createdAt);
  var currentTime = paymentTimestampValue_(current.createdAt);
  return candidateTime > currentTime || (candidateTime === currentTime && candidate.row > current.row);
}

function webpayRow_(sheet, rowNumber, row) {
  var payments = ordersSpreadsheet_().getSheetByName("PAYMENTS");
  var amount = 0;
  var paymentFound = false;
  if (payments && payments.getLastRow() >= 2) {
    var paymentRows = payments.getRange(2, 1, payments.getLastRow() - 1, 6).getValues();
    for (var index = paymentRows.length - 1; index >= 0; index--) {
      if (String(paymentRows[index][0]) === String(row[2])) {
        paymentFound = true;
        amount = Number(paymentRows[index][4]) || 0;
        break;
      }
    }
  }
  return { sheet: sheet, row: rowNumber, orderNumber: String(row[1]), paymentId: String(row[2]),
    buyOrder: String(row[3]), sessionId: String(row[4]), token: String(row[5]), status: String(row[6]),
    createdAt: row[7], updatedAt: row[8], formUrl: String(row[9]), amount: Number(row[10]) || amount,
    paymentFound: paymentFound };
}

function updateWebpayResult_(transaction, status) {
  return synchronizeWebpayTransaction_(transaction, status);
}

function synchronizeWebpayTransaction_(transaction, requestedStatus, context) {
  var spreadsheet = context ? context.spreadsheet : ordersSpreadsheet_();
  var payments = context ? context.paymentsSheet : spreadsheet.getSheetByName("PAYMENTS");
  var paymentRow = null;
  var paymentValues = null;
  if (context) {
    var indexedPayment = context.paymentsById[transaction.paymentId] || null;
    if (indexedPayment) {
      paymentRow = indexedPayment.row;
      paymentValues = indexedPayment.values;
    }
  } else if (payments && payments.getLastRow() >= 2) {
    var rows = payments.getRange(2, 1, payments.getLastRow() - 1, 6).getValues();
    for (var index = rows.length - 1; index >= 0; index--) {
      if (String(rows[index][0]) === transaction.paymentId) {
        paymentRow = index + 2;
        paymentValues = rows[index];
        break;
      }
    }
  }

  var transactionStatus = String(transaction.status || "pending").trim() || "pending";
  var paymentStatus = paymentValues ? String(paymentValues[5] || "").trim() : "";
  var effectiveStatus = transactionStatus === "confirmed" || paymentStatus === "confirmed"
    ? "confirmed" : String(requestedStatus || transactionStatus).trim();

  // confirmed es monotónico en ambas fuentes.
  if (transactionStatus !== effectiveStatus) {
    transaction.sheet.getRange(transaction.row, 7).setValue(effectiveStatus);
    transaction.sheet.getRange(transaction.row, 9).setValue(webpayTimestamp_(spreadsheet));
    transaction.status = effectiveStatus;
  }
  if (!payments) return effectiveStatus;
  if (paymentRow) {
    if (paymentStatus !== effectiveStatus) {
      payments.getRange(paymentRow, 6).setValue(effectiveStatus);
      paymentValues[5] = effectiveStatus;
    }
    transaction.paymentFound = true;
    return effectiveStatus;
  }

  var amount = Number(transaction.amount) || 0;
  var originalTimestamp = transaction.createdAt;
  // Para transacciones legacy sin monto o fecha autoritativos es más seguro no
  // inventar un ingreso. El estado Webpay igualmente queda reparado y una
  // consulta remota posterior puede aportar evidencia histórica.
  if (!(amount > 0) || !String(originalTimestamp || "").trim()) return effectiveStatus;
  var appendedPayment = [
    transaction.paymentId, transaction.orderNumber, originalTimestamp,
    "webpay", amount, effectiveStatus, ""
  ];
  payments.appendRow(appendedPayment);
  transaction.paymentFound = true;
  if (context) {
    context.paymentsById[transaction.paymentId] = { row: payments.getLastRow(), values: appendedPayment };
  }
  return effectiveStatus;
}

function webpayTimestamp_(spreadsheet) {
  return Utilities.formatDate(new Date(), spreadsheet.getSpreadsheetTimeZone(), "yyyy-MM-dd HH:mm:ss");
}

function webpayResultPage_(message) {
  return HtmlService.createHtmlOutput("<!doctype html><html><body><h2>" + escapeHtml_(message) +
    "</h2><p>Puedes volver a ArmaTuHandroll y consultar tu pedido.</p></body></html>").setTitle("Resultado Webpay");
}

function escapeHtml_(value) {
  return String(value).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
    .replace(/\"/g, "&quot;").replace(/'/g, "&#39;");
}
