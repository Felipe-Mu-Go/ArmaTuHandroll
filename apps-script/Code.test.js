const assert = require("node:assert/strict");
const fs = require("node:fs");
const vm = require("node:vm");
const { createHash, randomUUID } = require("node:crypto");

class FakeSheet {
  constructor(rows) {
    this.rows = rows.map((row) => row.slice());
    this.notes = rows.map((row) => row.map(() => ""));
    this.appendedRows = [];
    this.writes = 0;
    this.reads = 0;
  }
  getLastRow() { return this.rows.length; }
  getRange(row, column, rowCount = 1, columnCount = 1) {
    return {
      getValues: () => {
        this.reads += 1;
        return this.rows.slice(row - 1, row - 1 + rowCount)
          .map((values) => values.slice(column - 1, column - 1 + columnCount));
      },
      getValue: () => this.rows[row - 1] && this.rows[row - 1][column - 1],
      getNote: () => (this.notes[row - 1] && this.notes[row - 1][column - 1]) || "",
      getNotes: () => this.notes.slice(row - 1, row - 1 + rowCount)
        .map((values) => values.slice(column - 1, column - 1 + columnCount)),
      setValue: (value) => {
        while (this.rows.length < row) this.rows.push([]);
        this.rows[row - 1][column - 1] = this.parseCell(value);
        this.writes += 1;
      },
      setValues: (values) => {
        for (let r = 0; r < values.length; r++) {
          while (this.rows.length < row + r) this.rows.push([]);
          for (let c = 0; c < values[r].length; c++) {
            this.rows[row + r - 1][column + c - 1] = this.parseCell(values[r][c]);
          }
        }
        this.writes += 1;
      },
      setNote: (value) => {
        while (this.notes.length < row) this.notes.push([]);
        this.notes[row - 1][column - 1] = value;
        this.writes += 1;
      },
      clearNote: () => {
        if (this.notes[row - 1]) this.notes[row - 1][column - 1] = "";
        this.writes += 1;
      }
    };
  }
  appendRow(row) {
    this.appendedRows.push(row.slice());
    this.rows.push(Array.from(row, (value) => this.parseCell(value)));
    this.notes.push(row.map(() => ""));
    this.writes += 1;
  }
  parseCell(value) {
    return typeof value === "string" && value.startsWith("'") ? value.slice(1) : value;
  }
}

function harness({ transactionStatus = "pending", paymentStatus = "pending", missingPayment = false,
  transactionAmount = 12500, createdAt = "2026-09-07 10:30:00", orderAmount = 12500,
  onWaitLock = null, lockTimeouts = 0 } = {}) {
  const transactions = new FakeSheet([
    ["id", "order", "payment", "buy", "session", "token", "status", "created", "updated", "url"],
    ["WPT-1", "ORDER-1", "PAY-1", "BUY-1", "SESSION-1", "TOKEN-1", transactionStatus,
      createdAt, "now", "https://form.test", transactionAmount]
  ]);
  const payments = new FakeSheet([
    ["id", "order", "date", "method", "amount", "status", "proof"],
    ...(!missingPayment ? [["PAY-1", "ORDER-1", "now", "webpay", 12500, paymentStatus, ""]] : [])
  ]);
  const orders = new FakeSheet([
    ["order", "date", "products", "quantity", "amount", "eta", "name", "status"],
    ["ORDER-1", "now", "items", 1, orderAmount, "", "name", "pending_review"]
  ]);
  const adminDevices = new FakeSheet([
    ["installation_id", "label", "active"],
    ["ADMIN", "Admin de prueba", true],
    ["INACTIVE", "Dispositivo dado de baja", false]
  ]);
  const sheets = { WEBPAY_TRANSACTIONS: transactions, PAYMENTS: payments, "Hoja 1": orders, ADMIN_DEVICES: adminDevices };
  const spreadsheet = {
    getSheetByName: (name) => sheets[name] || null,
    insertSheet: (name) => (sheets[name] = new FakeSheet([])),
    getSpreadsheetTimeZone: () => "UTC"
  };
  const lockStats = { waits: 0, releases: 0, held: false };
  const scriptProperties = {
    ORDERS_SPREADSHEET_ID: "orders-sheet-test",
    WEBPAY_CALLBACK_SECRET: "callback-secret",
    ADMIN_PIN: "31572946"
  };
  const sandbox = {
    console,
    encodeURIComponent,
    SpreadsheetApp: {
      getActiveSpreadsheet: () => spreadsheet,
      openById: (id) => {
        assert.equal(id, "orders-sheet-test");
        return spreadsheet;
      },
      flush: () => {}
    },
    Utilities: {
      formatDate: (_date, _zone, pattern) => pattern === "yyyy-MM-dd" ? "2026-09-08" : "2026-09-08 00:00:00",
      getUuid: () => randomUUID(),
      DigestAlgorithm: { SHA_256: "sha256" },
      computeDigest: (algorithm, value) => createHash(algorithm).update(value).digest(),
      base64EncodeWebSafe: (value) => value.toString("base64url")
    },
    LockService: {
      getScriptLock: () => ({
        waitLock: () => {
          lockStats.waits += 1;
          if (lockStats.waits <= lockTimeouts) throw new Error("Lock timeout");
          assert.equal(lockStats.held, false, "recursive ScriptLock acquisition");
          lockStats.held = true;
          if (onWaitLock) onWaitLock({ transactions, payments });
        },
        hasLock: () => lockStats.held,
        releaseLock: () => { lockStats.held = false; lockStats.releases += 1; }
      })
    },
    PropertiesService: {
      getScriptProperties: () => ({
        getProperty: (name) => scriptProperties[name] || null,
        setProperties: (values) => Object.assign(scriptProperties, values),
        setProperty: (name, value) => { scriptProperties[name] = value; },
        deleteProperty: (name) => { delete scriptProperties[name]; }
      })
    },
    HtmlService: { createHtmlOutput: (html) => ({ html, setTitle() { return this; } }) },
    ContentService: {
      MimeType: { JSON: "json" },
      createTextOutput: (text) => ({ text, setMimeType() { return this; } })
    }
  };
  vm.createContext(sandbox);
  vm.runInContext(fs.readFileSync(`${__dirname}/Code.gs`, "utf8"), sandbox);
  vm.runInContext(fs.readFileSync(__dirname + "/OrderStatusNotificationTrigger.gs", "utf8"), sandbox);
  sandbox.getWebpayConfig_ = () => ({ commerceCode: "commerce", apiKey: "secret" });
  return { sandbox, orders, transactions, payments, adminDevices, lockStats, scriptProperties };
}

const tests = [];
function test(name, operation) { tests.push({ name, operation }); }
function statuses(state) {
  return [state.transactions.rows[1][6], state.payments.rows[1] && state.payments.rows[1][5]];
}

test("webpayFetch sends credentials and JSON payload", () => {
  const { sandbox } = harness();
  let captured;
  sandbox.UrlFetchApp = { fetch(url, options) {
    captured = { url, options };
    return { getResponseCode: () => 200, getContentText: () => '{"token":"token"}' };
  } };
  const result = sandbox.webpayFetch_("https://api.test", "post", { amount: 12500 },
    { commerceCode: "commerce", apiKey: "secret" });
  assert.equal(result.code, 200);
  assert.equal(captured.options.headers["Tbk-Api-Key-Id"], "commerce");
  assert.deepEqual(JSON.parse(captured.options.payload), { amount: 12500 });
});

test("transaction creation sends Transbank to Worker and opens Webpay through Apps Script", () => {
  const state = harness({ transactionStatus: "failed", paymentStatus: "failed" });
  let creationPayload;
  state.sandbox.getWebpayConfig_ = () => ({
    commerceCode: "commerce",
    apiKey: "secret",
    returnUrl: "https://worker.test/callback",
    appUrl: "https://apps-script.test/exec"
  });
  state.sandbox.webpayFetch_ = (_url, method, payload) => {
    assert.equal(method, "post");
    creationPayload = payload;
    return { code: 200, body: { token: "NEW-TOKEN", url: "https://webpay.test/form" } };
  };

  const response = JSON.parse(
    state.sandbox.createWebpayTransaction_({ orderNumber: "ORDER-1" }).text
  );

  assert.equal(response.success, true);
  assert.equal(creationPayload.return_url, "https://worker.test/callback");
  assert.equal(
    response.redirectUrl,
    "https://apps-script.test/exec?action=openWebpay&token=NEW-TOKEN"
  );
});
test("commit confirms a valid response", () => {
  const state = harness();
  state.sandbox.webpayFetch_ = () => ({ code: 200, body: {
    status: "AUTHORIZED", response_code: 0, amount: 12500, buy_order: "BUY-1",
    session_id: "SESSION-1", authorization_code: "AUTH", payment_type_code: "VD"
  } });
  assert.equal(state.sandbox.commitWebpayTransaction_("TOKEN-1"), true);
  assert.deepEqual(statuses(state), ["confirmed", "confirmed"]);
});

test("Cloudflare callback with the shared secret confirms payment", () => {
  const state = harness();
  state.sandbox.webpayFetch_ = () => ({ code: 200, body: {
    status: "AUTHORIZED", response_code: 0, amount: 12500, buy_order: "BUY-1",
    session_id: "SESSION-1", authorization_code: "AUTH", payment_type_code: "VD"
  } });
  const response = JSON.parse(state.sandbox.doPost({
    postData: { contents: JSON.stringify({
      action: "processWebpayCallback",
      callbackSecret: "callback-secret",
      tokenWs: "TOKEN-1",
      tbkToken: ""
    }) }
  }).text);
  assert.equal(response.success, true);
  assert.equal(response.paymentStatus, "confirmed");
  assert.equal(response.orderNumber, "ORDER-1");
  assert.deepEqual(statuses(state), ["confirmed", "confirmed"]);
  assert.equal(state.transactions.rows[1][6], "confirmed");
  assert.equal(state.sandbox.findOrderForWebpay_(
    state.sandbox.SpreadsheetApp.getActiveSpreadsheet().getSheetByName("Hoja 1"), "ORDER-1"
  ).status, "pending_review");
});

test("Cloudflare callback rejects an incorrect shared secret", () => {
  const state = harness();
  let remoteCalls = 0;
  state.sandbox.webpayFetch_ = () => { remoteCalls += 1; };
  const response = JSON.parse(state.sandbox.doPost({
    postData: { contents: JSON.stringify({
      action: "processWebpayCallback", callbackSecret: "wrong", tokenWs: "TOKEN-1"
    }) }
  }).text);
  assert.equal(response.success, false);
  assert.equal(remoteCalls, 0);
  assert.deepEqual(statuses(state), ["pending", "pending"]);
});

test("Cloudflare cancellation callback records a cancelled payment", () => {
  const state = harness();
  const response = JSON.parse(state.sandbox.doPost({
    postData: { contents: JSON.stringify({
      action: "processWebpayCallback", callbackSecret: "callback-secret", tbkToken: "TOKEN-1"
    }) }
  }).text);
  assert.equal(response.success, true);
  assert.equal(response.paymentStatus, "cancelled");
  assert.deepEqual(statuses(state), ["cancelled", "cancelled"]);
});

test("repeated confirmed Cloudflare callback is idempotent", () => {
  const state = harness();
  let remoteCalls = 0;
  state.sandbox.webpayFetch_ = () => {
    remoteCalls += 1;
    return { code: 200, body: {
      status: "AUTHORIZED", response_code: 0, amount: 12500, buy_order: "BUY-1",
      session_id: "SESSION-1", authorization_code: "AUTH", payment_type_code: "VD"
    } };
  };
  const event = { postData: { contents: JSON.stringify({
    action: "processWebpayCallback", callbackSecret: "callback-secret", tokenWs: "TOKEN-1"
  }) } };
  assert.equal(JSON.parse(state.sandbox.doPost(event).text).paymentStatus, "confirmed");
  const writes = state.transactions.writes + state.payments.writes;
  assert.equal(JSON.parse(state.sandbox.doPost(event).text).paymentStatus, "confirmed");
  assert.equal(remoteCalls, 1);
  assert.equal(state.transactions.writes + state.payments.writes, writes);
});

test("confirmed Cloudflare callback keeps duplicate Webpay creation blocked", () => {
  const state = harness();
  state.sandbox.webpayFetch_ = () => ({ code: 200, body: {
    status: "AUTHORIZED", response_code: 0, amount: 12500, buy_order: "BUY-1",
    session_id: "SESSION-1", authorization_code: "AUTH", payment_type_code: "VD"
  } });
  state.sandbox.processWebpayCallback_({
    callbackSecret: "callback-secret", tokenWs: "TOKEN-1"
  });
  const duplicate = JSON.parse(
    state.sandbox.createWebpayTransaction_({ orderNumber: "ORDER-1" }).text
  );
  assert.equal(duplicate.success, false);
  assert.match(duplicate.message, /pago confirmado/);
});
test("commit rejects mismatched transaction data", () => {
  const state = harness();
  state.sandbox.webpayFetch_ = () => ({ code: 200, body: {
    status: "AUTHORIZED", response_code: 0, amount: 1, buy_order: "BUY-1",
    session_id: "SESSION-1", authorization_code: "AUTH", payment_type_code: "VD"
  } });
  assert.equal(state.sandbox.commitWebpayTransaction_("TOKEN-1"), false);
  assert.deepEqual(statuses(state), ["failed", "failed"]);
});

test("ambiguous commit keeps pending for later reconciliation", () => {
  const state = harness();
  state.sandbox.webpayFetch_ = () => { throw new Error("network lost after PUT"); };
  assert.equal(state.sandbox.commitWebpayTransaction_("TOKEN-1"), false);
  assert.deepEqual(statuses(state), ["pending", "pending"]);
});

test("status reconciliation confirms without repeating commit PUT", () => {
  const state = harness();
  const methods = [];
  state.sandbox.webpayFetch_ = (_url, method) => {
    methods.push(method);
    return { code: 200, body: {
      status: "AUTHORIZED", response_code: 0, amount: 12500, buy_order: "BUY-1",
      session_id: "SESSION-1", authorization_code: "AUTH", payment_type_code: "VD"
    } };
  };
  assert.equal(state.sandbox.reconcileWebpayTransaction_("TOKEN-1").status, "confirmed");
  assert.deepEqual(methods, ["get"]);
});

test("reconciliation repairs confirmed transaction with pending payment", () => {
  const state = harness({ transactionStatus: "confirmed", paymentStatus: "pending" });
  let remoteCalls = 0;
  state.sandbox.webpayFetch_ = () => { remoteCalls += 1; throw new Error("unexpected"); };
  assert.equal(state.sandbox.reconcileWebpayTransaction_("TOKEN-1").status, "confirmed");
  assert.deepEqual(statuses(state), ["confirmed", "confirmed"]);
  assert.equal(remoteCalls, 0);
});

test("reconciliation rebuilds a missing confirmed payment", () => {
  const state = harness({ transactionStatus: "confirmed", missingPayment: true });
  state.sandbox.webpayFetch_ = () => { throw new Error("unexpected"); };
  state.sandbox.reconcileWebpayTransaction_("TOKEN-1");
  assert.deepEqual(statuses(state), ["confirmed", "confirmed"]);
  assert.equal(state.payments.rows[1][4], 12500);
  assert.equal(state.payments.rows[1][2], "2026-09-07 10:30:00");
});

test("historical repair preserves its day in payment listings", () => {
  const state = harness({ transactionStatus: "confirmed", missingPayment: true,
    createdAt: "2026-09-01 08:15:00" });
  state.sandbox.reconcileWebpayTransaction_("TOKEN-1");
  const listed = JSON.parse(state.sandbox.listPayments_().text).payments;
  assert.equal(listed[0].dateTime, "2026-09-01 08:15:00");
  assert.equal(listed[0].isToday, false);
});

test("normal Android status route repairs local Webpay state", () => {
  const state = harness({ transactionStatus: "confirmed", paymentStatus: "pending" });
  let remoteCalls = 0;
  state.sandbox.webpayFetch_ = () => { remoteCalls += 1; };
  const response = JSON.parse(state.sandbox.doGet({ parameter: { orderNumber: "ORDER-1" } }).text);
  assert.equal(response.paymentStatus, "confirmed");
  assert.deepEqual(statuses(state), ["confirmed", "confirmed"]);
  assert.equal(remoteCalls, 0);
});

test("historical reconstructed failure cannot override a newer confirmation", () => {
  const state = harness({ transactionStatus: "cancelled", missingPayment: true,
    createdAt: "2026-08-01 10:00:00" });
  state.payments.appendRow(["PAY-2", "ORDER-1", "2026-09-01 10:00:00", "webpay", 13000, "confirmed", ""]);
  state.sandbox.reconcileWebpayTransaction_("TOKEN-1");
  const latest = state.sandbox.getLatestPaymentsMap_()["ORDER-1"];
  assert.equal(latest.paymentStatus, "confirmed");
  assert.equal(latest.amount, 13000);
});

test("payment chronology is independent of physical row order", () => {
  const state = harness({ transactionStatus: "confirmed", paymentStatus: "confirmed" });
  state.payments.rows[1][2] = "2026-09-02 10:00:00";
  state.payments.appendRow(["PAY-OLD", "ORDER-1", "2026-08-01 10:00:00", "webpay", 100, "failed", ""]);
  const latest = state.sandbox.getLatestPaymentsMap_()["ORDER-1"];
  assert.equal(latest.paymentStatus, "confirmed");
  assert.equal(latest.amount, 12500);
});

for (const laterStatus of ["failed", "cancelled"]) {
  test(`earlier confirmed Webpay attempt wins over later ${laterStatus} attempt`, () => {
    const state = harness({ transactionStatus: "confirmed", missingPayment: true,
      createdAt: "2026-09-01 10:00:00" });
    state.transactions.appendRow(["WPT-2", "ORDER-1", "PAY-2", "BUY-2", "SESSION-2", "TOKEN-2",
      laterStatus, "2026-09-02 10:00:00", "now", "https://form.test", 13000]);
    state.payments.appendRow(["PAY-2", "ORDER-1", "2026-09-02 10:00:00", "webpay", 13000, laterStatus, ""]);
    let remoteCalls = 0;
    state.sandbox.webpayFetch_ = () => { remoteCalls += 1; };
    const response = JSON.parse(state.sandbox.getWebpayStatus_("ORDER-1").text);
    assert.equal(response.paymentStatus, "confirmed");
    assert.equal(state.payments.rows.find((row) => row[0] === "PAY-1")[5], "confirmed");
    assert.equal(remoteCalls, 0);
  });
}

test("multiple pending attempts reconcile only the newest attempt", () => {
  const state = harness({ createdAt: "2026-09-01 10:00:00" });
  state.transactions.appendRow(["WPT-2", "ORDER-1", "PAY-2", "BUY-2", "SESSION-2", "TOKEN-2",
    "pending", "2026-09-02 10:00:00", "now", "https://form.test", 13000]);
  state.payments.appendRow(["PAY-2", "ORDER-1", "2026-09-02 10:00:00", "webpay", 13000, "pending", ""]);
  const requested = [];
  state.sandbox.webpayFetch_ = (url) => {
    requested.push(url);
    return { code: 200, body: { status: "INITIALIZED" } };
  };
  assert.equal(state.sandbox.reconcileWebpayOrder_("ORDER-1", true), "pending");
  assert.equal(requested.length, 1);
  assert.match(requested[0], /TOKEN-2$/);
});

test("commit does not charge a pending attempt after another attempt confirmed", () => {
  const state = harness({ transactionStatus: "confirmed", paymentStatus: "confirmed",
    createdAt: "2026-09-01 10:00:00" });
  state.transactions.appendRow(["WPT-2", "ORDER-1", "PAY-2", "BUY-2", "SESSION-2", "TOKEN-2",
    "pending", "2026-09-02 10:00:00", "now", "https://form.test", 13000]);
  state.payments.appendRow(["PAY-2", "ORDER-1", "2026-09-02 10:00:00", "webpay", 13000, "pending", ""]);
  let remoteCalls = 0;
  state.sandbox.webpayFetch_ = () => { remoteCalls += 1; throw new Error("unexpected"); };
  assert.equal(state.sandbox.commitWebpayTransaction_("TOKEN-2"), true);
  assert.equal(remoteCalls, 0);
  assert.equal(state.transactions.rows[2][6], "pending");
  assert.equal(state.payments.rows[1][5], "confirmed");
});

test("listOrders performs the same local repair as client polling", () => {
  const state = harness({ transactionStatus: "confirmed", paymentStatus: "pending" });
  const response = postTransfer(state, { action: "listOrders", installationId: "ADMIN" });
  assert.equal(response.orders[0].paymentStatus, "confirmed");
  assert.deepEqual(statuses(state), ["confirmed", "confirmed"]);
});

test("administrative acceptance repairs Webpay before checking payment", () => {
  const state = harness({ transactionStatus: "confirmed", paymentStatus: "pending" });
  state.sandbox.isAdminDeviceAuthorized_ = () => true;
  const response = postTransfer(state, {
    action: "updateOrderStatus", installationId: "ADMIN", orderNumber: "ORDER-1", newStatus: "accepted"
  });
  assert.equal(response.success, true);
  assert.equal(state.payments.rows[1][5], "confirmed");
  assert.equal(state.sandbox.SpreadsheetApp.getActiveSpreadsheet().getSheetByName("Hoja 1").rows[1][7], "accepted");
});

test("creation cannot charge again when only Webpay records confirmation", () => {
  const state = harness({ transactionStatus: "confirmed", missingPayment: true });
  let remoteCalls = 0;
  state.sandbox.webpayFetch_ = () => { remoteCalls += 1; };
  const response = JSON.parse(state.sandbox.createWebpayTransaction_({ orderNumber: "ORDER-1" }).text);
  assert.equal(response.success, false);
  assert.equal(remoteCalls, 0);
});

test("commit promotes a confirmed payment without a remote request", () => {
  const state = harness({ transactionStatus: "pending", paymentStatus: "confirmed" });
  let remoteCalls = 0;
  state.sandbox.webpayFetch_ = () => { remoteCalls += 1; throw new Error("unexpected"); };
  assert.equal(state.sandbox.commitWebpayTransaction_("TOKEN-1"), true);
  assert.deepEqual(statuses(state), ["confirmed", "confirmed"]);
  assert.equal(remoteCalls, 0);
});

test("rebuild uses charged transaction amount after order amount changes", () => {
  const state = harness({ transactionStatus: "confirmed", missingPayment: true,
    transactionAmount: 12500, orderAmount: 99000 });
  state.sandbox.reconcileWebpayTransaction_("TOKEN-1");
  assert.equal(state.payments.rows[1][4], 12500);
});

test("rebuild uses charged transaction amount when the order disappeared", () => {
  const state = harness({ transactionStatus: "confirmed", missingPayment: true,
    transactionAmount: 12500 });
  state.sandbox.SpreadsheetApp.getActiveSpreadsheet().getSheetByName("Hoja 1").rows.splice(1, 1);
  state.sandbox.reconcileWebpayTransaction_("TOKEN-1");
  assert.equal(state.payments.rows[1][4], 12500);
});

test("legacy transaction without authoritative amount is not invented", () => {
  const state = harness({ transactionStatus: "confirmed", missingPayment: true,
    transactionAmount: 0, orderAmount: 99000 });
  state.sandbox.reconcileWebpayTransaction_("TOKEN-1");
  assert.equal(state.payments.getLastRow(), 1);
  assert.equal(state.transactions.rows[1][6], "confirmed");
});

test("terminal legacy confirmation recovers amount through verified status", () => {
  const state = harness({ transactionStatus: "confirmed", missingPayment: true,
    transactionAmount: 0, orderAmount: 99000 });
  let remoteCalls = 0;
  state.sandbox.webpayFetch_ = () => {
    remoteCalls += 1;
    return { code: 200, body: {
      status: "AUTHORIZED", response_code: 0, amount: 12500, buy_order: "BUY-1",
      session_id: "SESSION-1", authorization_code: "AUTH", payment_type_code: "VD"
    } };
  };
  assert.equal(state.sandbox.reconcileWebpayTransaction_("TOKEN-1").status, "confirmed");
  assert.equal(remoteCalls, 1);
  assert.equal(state.transactions.rows[1][10], 12500);
  assert.equal(state.payments.rows[1][4], 12500);
  assert.equal(state.payments.rows[1][5], "confirmed");
});

test("Android polling preserves reconciled confirmation over inferior payment row", () => {
  const state = harness({ transactionStatus: "confirmed", missingPayment: true });
  state.payments.appendRow(["PAY-LATER", "ORDER-1", "2026-09-08 12:00:00", "webpay", 12500, "failed", ""]);
  const response = JSON.parse(state.sandbox.doGet({ parameter: { orderNumber: "ORDER-1" } }).text);
  assert.equal(response.paymentStatus, "confirmed");
});

test("admin batch reconciliation scans each financial sheet a constant number of times", () => {
  const state = harness({ transactionStatus: "confirmed", paymentStatus: "pending" });
  for (let index = 2; index <= 40; index++) {
    const order = `ORDER-${index}`;
    state.sandbox.SpreadsheetApp.getActiveSpreadsheet().getSheetByName("Hoja 1").appendRow(
      [order, "now", "items", 1, 1000, "", "name", "pending_review"]);
    state.transactions.appendRow([`WPT-${index}`, order, `PAY-${index}`, `BUY-${index}`, `SESSION-${index}`,
      `TOKEN-${index}`, "confirmed", "2026-09-01 10:00:00", "now", "https://form.test", 1000]);
    state.payments.appendRow([`PAY-${index}`, order, "2026-09-01 10:00:00", "webpay", 1000, "pending", ""]);
  }
  state.transactions.reads = 0;
  state.payments.reads = 0;
  postTransfer(state, { action: "listOrders", installationId: "ADMIN" });
  assert.equal(state.transactions.reads, 1);
  assert.equal(state.payments.reads, 2); // índice de reconciliación + mapa final de respuesta.
});

test("remote terminal state replaces cached pending state in the same poll", () => {
  const state = harness();
  state.sandbox.webpayFetch_ = () => ({ code: 200, body: { status: "FAILED" } });
  assert.equal(state.sandbox.reconcileWebpayOrder_("ORDER-1", true), "failed");
  assert.deepEqual(statuses(state), ["failed", "failed"]);
});

test("admin list repairs confirmed transactions for active orders older than the recent window", () => {
  const state = harness({ transactionStatus: "confirmed", missingPayment: true,
    createdAt: "2026-08-01 10:00:00" });
  const orders = state.sandbox.SpreadsheetApp.getActiveSpreadsheet().getSheetByName("Hoja 1");
  for (let index = 2; index <= 61; index++) {
    orders.appendRow([`ORDER-${index}`, "now", "items", 1, 1000, "", "name", "delivered"]);
  }
  const response = postTransfer(state, { action: "listOrders", installationId: "ADMIN" });
  assert.equal(response.orders.length, 51);
  assert.equal(response.orders.find((order) => order.orderNumber === "ORDER-1").paymentStatus, "confirmed");
  assert.equal(state.payments.rows.find((row) => row[0] === "PAY-1")[5], "confirmed");
});

test("successful commit recovers authoritative amount for a legacy transaction", () => {
  const state = harness({ transactionStatus: "pending", missingPayment: true,
    transactionAmount: 0, orderAmount: 99000 });
  state.sandbox.webpayFetch_ = () => ({ code: 200, body: {
    status: "AUTHORIZED", response_code: 0, amount: 12500, buy_order: "BUY-1",
    session_id: "SESSION-1", authorization_code: "AUTH", payment_type_code: "VD"
  } });
  assert.equal(state.sandbox.commitWebpayTransaction_("TOKEN-1"), true);
  assert.equal(state.transactions.rows[1][10], 12500);
  assert.equal(state.payments.rows[1][4], 12500);
  assert.notEqual(state.payments.rows[1][4], 99000);
});

for (const terminal of ["failed", "cancelled"]) {
  test(`confirmed payment wins over ${terminal} transaction`, () => {
    const state = harness({ transactionStatus: terminal, paymentStatus: "confirmed" });
    assert.equal(state.sandbox.reconcileWebpayTransaction_("TOKEN-1").status, "confirmed");
    assert.deepEqual(statuses(state), ["confirmed", "confirmed"]);
  });
}

test("already synchronized terminal reconciliation is idempotent", () => {
  const state = harness({ transactionStatus: "confirmed", paymentStatus: "confirmed" });
  let remoteCalls = 0;
  state.sandbox.webpayFetch_ = () => { remoteCalls += 1; };
  state.sandbox.reconcileWebpayTransaction_("TOKEN-1");
  const writes = state.transactions.writes + state.payments.writes;
  state.sandbox.reconcileWebpayTransaction_("TOKEN-1");
  assert.equal(state.transactions.writes + state.payments.writes, writes);
  assert.equal(remoteCalls, 0);
});

test("hasConfirmedPayment observes a repaired payment", () => {
  const state = harness({ transactionStatus: "confirmed", paymentStatus: "pending" });
  state.sandbox.reconcileWebpayTransaction_("TOKEN-1");
  assert.equal(state.sandbox.hasConfirmedPayment_(state.payments, "ORDER-1"), true);
});

test("pending transaction can be cancelled under one lock", () => {
  const state = harness();
  assert.equal(state.sandbox.cancelWebpayTransaction_("TOKEN-1"), "cancelled");
  assert.deepEqual(statuses(state), ["cancelled", "cancelled"]);
  assert.deepEqual([state.lockStats.waits, state.lockStats.releases], [1, 1]);
});

test("cancellation rereads after lock and loses a race with confirmation", () => {
  const state = harness({ onWaitLock: ({ transactions, payments }) => {
    transactions.rows[1][6] = "confirmed";
    payments.rows[1][5] = "confirmed";
  } });
  assert.equal(state.sandbox.cancelWebpayTransaction_("TOKEN-1"), "confirmed");
  assert.deepEqual(statuses(state), ["confirmed", "confirmed"]);
  assert.deepEqual([state.lockStats.waits, state.lockStats.releases], [1, 1]);
});

test("confirmed payment blocks cancellation and repairs transaction", () => {
  const state = harness({ transactionStatus: "pending", paymentStatus: "confirmed" });
  assert.equal(state.sandbox.cancelWebpayTransaction_("TOKEN-1"), "confirmed");
  assert.deepEqual(statuses(state), ["confirmed", "confirmed"]);
});

test("repeated cancellation callbacks cannot degrade confirmation", () => {
  const state = harness({ transactionStatus: "confirmed", paymentStatus: "confirmed" });
  assert.equal(state.sandbox.cancelWebpayTransaction_("TOKEN-1"), "confirmed");
  const writes = state.transactions.writes + state.payments.writes;
  assert.equal(state.sandbox.cancelWebpayTransaction_("TOKEN-1"), "confirmed");
  assert.deepEqual(statuses(state), ["confirmed", "confirmed"]);
  assert.equal(state.transactions.writes + state.payments.writes, writes);
  assert.deepEqual([state.lockStats.waits, state.lockStats.releases], [2, 2]);
});

test("Webpay lock is released when the protected operation throws", () => {
  const state = harness();
  assert.throws(() => state.sandbox.withWebpayLock_(() => { throw new Error("boom"); }), /boom/);
  assert.deepEqual([state.lockStats.waits, state.lockStats.releases, state.lockStats.held], [1, 1, false]);
});

test("token callback lock timeout remains recoverable by polling", () => {
  const state = harness({ lockTimeouts: 2 });
  let remoteCalls = 0;
  state.sandbox.webpayFetch_ = (_url, method) => {
    remoteCalls += 1;
    return { code: 200, body: {
      status: "AUTHORIZED", response_code: 0, amount: 12500, buy_order: "BUY-1",
      session_id: "SESSION-1", authorization_code: "AUTH", payment_type_code: "VD"
    } };
  };
  assert.equal(state.sandbox.commitWebpayTransaction_("TOKEN-1"), null);
  assert.deepEqual(statuses(state), ["pending", "pending"]);
  assert.equal(remoteCalls, 0);
  assert.equal(state.sandbox.reconcileWebpayTransaction_("TOKEN-1").status, "confirmed");
  assert.deepEqual(statuses(state), ["confirmed", "confirmed"]);
  assert.equal(remoteCalls, 1); // status GET confirma sin repetir el commit PUT.
  assert.deepEqual([state.lockStats.waits, state.lockStats.releases], [3, 1]);
});

test("a transient cancellation lock timeout is retried deterministically", () => {
  const state = harness({ lockTimeouts: 1 });
  assert.equal(state.sandbox.cancelWebpayTransaction_("TOKEN-1"), "cancelled");
  assert.deepEqual(statuses(state), ["cancelled", "cancelled"]);
  assert.deepEqual([state.lockStats.waits, state.lockStats.releases], [2, 1]);
});

test("historical reconstructed payment cannot displace a newer payment from the 100-row list", () => {
  const state = harness({ transactionStatus: "confirmed", missingPayment: true,
    createdAt: "2020-01-01 10:00:00" });
  for (let index = 1; index <= 101; index++) {
    state.payments.appendRow([`RECENT-${index}`, `RECENT-ORDER-${index}`,
      `2026-09-${String((index % 9) + 1).padStart(2, "0")} 12:${String(index % 60).padStart(2, "0")}:00`,
      "cash", index, "confirmed", ""]);
  }
  state.sandbox.reconcileWebpayTransaction_("TOKEN-1");
  const listed = JSON.parse(state.sandbox.listPayments_().text).payments;
  assert.equal(listed.length, 100);
  assert.equal(listed.some((payment) => payment.paymentId === "PAY-1"), false);
  assert.equal(listed.some((payment) => payment.paymentId === "RECENT-101"), true);
});

test("cancellation survives both lock timeouts and is recovered later", () => {
  const state = harness({ lockTimeouts: 2 });
  assert.equal(state.sandbox.cancelWebpayTransaction_("TOKEN-1"), "pending");
  assert.equal(state.transactions.notes[1][5], "webpay_cancel_requested");
  assert.equal(state.sandbox.reconcileWebpayTransaction_("TOKEN-1").status, "cancelled");
  assert.deepEqual(statuses(state), ["cancelled", "cancelled"]);
  assert.equal(state.transactions.notes[1][5], "");
});

test("confirmation wins over a durable delayed cancellation", () => {
  const state = harness({ lockTimeouts: 2 });
  assert.equal(state.sandbox.cancelWebpayTransaction_("TOKEN-1"), "pending");
  state.transactions.rows[1][6] = "confirmed";
  state.payments.rows[1][5] = "confirmed";
  assert.equal(state.sandbox.reconcileWebpayTransaction_("TOKEN-1").status, "confirmed");
  assert.deepEqual(statuses(state), ["confirmed", "confirmed"]);
  assert.equal(state.transactions.notes[1][5], "");
});

test("repeated callback after delayed cancellation is idempotent", () => {
  const state = harness({ lockTimeouts: 2 });
  assert.equal(state.sandbox.cancelWebpayTransaction_("TOKEN-1"), "pending");
  assert.equal(state.sandbox.cancelWebpayTransaction_("TOKEN-1"), "cancelled");
  const writes = state.transactions.writes + state.payments.writes;
  assert.equal(state.sandbox.cancelWebpayTransaction_("TOKEN-1"), "cancelled");
  assert.equal(state.transactions.writes + state.payments.writes, writes);
});

function authorizedStatus(state) {
  let calls = 0;
  state.sandbox.webpayFetch_ = () => {
    calls += 1;
    return { code: 200, body: {
      status: "AUTHORIZED", response_code: 0, amount: 12500, buy_order: "BUY-1",
      session_id: "SESSION-1", authorization_code: "AUTH", payment_type_code: "VD"
    } };
  };
  return () => calls;
}

test("ambiguous Webpay resolved as authorized blocks cash registration", () => {
  const state = harness();
  state.sandbox.isAdminDeviceAuthorized_ = () => true;
  const calls = authorizedStatus(state);
  const response = postTransfer(state, {
    action: "registerPayment", installationId: "ADMIN", orderNumber: "ORDER-1", paymentMethod: "cash"
  });
  assert.equal(response.success, false);
  assert.equal(calls(), 1);
  assert.equal(state.payments.rows.length, 2);
  assert.equal(state.payments.rows[1][5], "confirmed");
});

test("ambiguous Webpay resolved as authorized blocks transfer reporting", () => {
  const state = harness();
  const calls = authorizedStatus(state);
  const response = JSON.parse(state.sandbox.reportTransfer_({ orderNumber: "ORDER-1" }).text);
  assert.equal(response.success, false);
  assert.equal(calls(), 1);
  assert.equal(state.payments.rows.length, 2);
});

test("ambiguous Webpay resolved as authorized blocks order rejection", () => {
  const state = harness();
  state.sandbox.isAdminDeviceAuthorized_ = () => true;
  const calls = authorizedStatus(state);
  const response = postTransfer(state, {
    action: "rejectOrder", installationId: "ADMIN", orderNumber: "ORDER-1", reason: "store_closed"
  });
  assert.equal(response.success, false);
  assert.equal(calls(), 1);
  assert.equal(state.sandbox.SpreadsheetApp.getActiveSpreadsheet().getSheetByName("Hoja 1").rows[1][7], "pending_review");
});

test("definitively failed Webpay allows cash registration", () => {
  const state = harness();
  state.sandbox.isAdminDeviceAuthorized_ = () => true;
  state.sandbox.webpayFetch_ = () => ({ code: 200, body: { status: "FAILED" } });
  const response = postTransfer(state, {
    action: "registerPayment", installationId: "ADMIN", orderNumber: "ORDER-1", paymentMethod: "cash"
  });
  assert.equal(response.success, true);
  assert.equal(state.payments.rows.at(-1)[5], "confirmed");
});

test("unresolved Webpay status blocks irreversible payment changes", () => {
  const state = harness();
  state.sandbox.isAdminDeviceAuthorized_ = () => true;
  state.sandbox.webpayFetch_ = () => { throw new Error("status unavailable"); };
  const response = postTransfer(state, {
    action: "registerPayment", installationId: "ADMIN", orderNumber: "ORDER-1", paymentMethod: "cash"
  });
  assert.equal(response.success, false);
  assert.deepEqual(statuses(state), ["pending", "pending"]);
  assert.equal(state.payments.rows.length, 2);
});

test("local confirmation blocks irreversible change without status GET", () => {
  const state = harness({ transactionStatus: "confirmed", paymentStatus: "confirmed" });
  state.sandbox.isAdminDeviceAuthorized_ = () => true;
  let remoteCalls = 0;
  state.sandbox.webpayFetch_ = () => { remoteCalls += 1; };
  const response = postTransfer(state, {
    action: "registerPayment", installationId: "ADMIN", orderNumber: "ORDER-1", paymentMethod: "cash"
  });
  assert.equal(response.success, false);
  assert.equal(remoteCalls, 0);
});

test("confirmed attempt among multiple attempts blocks irreversible change without GET", () => {
  const state = harness({ transactionStatus: "confirmed", paymentStatus: "confirmed" });
  state.transactions.appendRow(["WPT-2", "ORDER-1", "PAY-2", "BUY-2", "SESSION-2", "TOKEN-2",
    "pending", "2026-09-08 10:00:00", "now", "https://form.test", 12500]);
  state.payments.appendRow(["PAY-2", "ORDER-1", "2026-09-08 10:00:00", "webpay", 12500, "pending", ""]);
  state.sandbox.isAdminDeviceAuthorized_ = () => true;
  let remoteCalls = 0;
  state.sandbox.webpayFetch_ = () => { remoteCalls += 1; };
  const response = postTransfer(state, {
    action: "registerPayment", installationId: "ADMIN", orderNumber: "ORDER-1", paymentMethod: "cash"
  });
  assert.equal(response.success, false);
  assert.equal(remoteCalls, 0);
  assert.equal(state.payments.rows[1][5], "confirmed");
});

test("listPayments endpoint reconciles confirmed Webpay before responding", () => {
  const state = harness({ transactionStatus: "confirmed", paymentStatus: "pending" });
  const response = postTransfer(state, { action: "listPayments", installationId: "ADMIN" });
  assert.equal(response.payments.length, 1);
  assert.equal(response.payments[0].paymentStatus, "confirmed");
  assert.deepEqual(statuses(state), ["confirmed", "confirmed"]);
});

test("cancellation marker survives without PAYMENTS and is recovered", () => {
  const state = harness({ missingPayment: true, lockTimeouts: 2 });
  assert.equal(state.sandbox.cancelWebpayTransaction_("TOKEN-1"), "pending");
  assert.equal(state.transactions.notes[1][5], "webpay_cancel_requested");
  assert.equal(state.sandbox.reconcileWebpayTransaction_("TOKEN-1").status, "cancelled");
  assert.equal(state.transactions.rows[1][6], "cancelled");
  assert.equal(state.transactions.notes[1][5], "");
});

test("confirmation wins over cancellation marker without PAYMENTS", () => {
  const state = harness({ missingPayment: true, lockTimeouts: 2 });
  assert.equal(state.sandbox.cancelWebpayTransaction_("TOKEN-1"), "pending");
  state.transactions.rows[1][6] = "confirmed";
  assert.equal(state.sandbox.reconcileWebpayTransaction_("TOKEN-1").status, "confirmed");
  assert.equal(state.transactions.notes[1][5], "");
});

test("repeated missing-payment cancellation callback is idempotent", () => {
  const state = harness({ missingPayment: true, lockTimeouts: 2 });
  assert.equal(state.sandbox.cancelWebpayTransaction_("TOKEN-1"), "pending");
  assert.equal(state.sandbox.cancelWebpayTransaction_("TOKEN-1"), "cancelled");
  const writes = state.transactions.writes + state.payments.writes;
  assert.equal(state.sandbox.cancelWebpayTransaction_("TOKEN-1"), "cancelled");
  assert.equal(state.transactions.writes + state.payments.writes, writes);
});

test("ambiguous 422 commit stays active and later reconciles as authorized", () => {
  const state = harness();
  state.sandbox.webpayFetch_ = () => ({ code: 422, body: { error: "already processed" } });
  assert.equal(state.sandbox.commitWebpayTransaction_("TOKEN-1"), false);
  assert.deepEqual(statuses(state), ["pending", "pending"]);
  assert.equal(state.sandbox.hasActiveWebpay_(state.transactions, "ORDER-1"), true);
  const duplicate = JSON.parse(state.sandbox.createWebpayTransaction_({ orderNumber: "ORDER-1" }).text);
  assert.equal(duplicate.success, false);
  state.sandbox.webpayFetch_ = () => ({ code: 200, body: {
    status: "AUTHORIZED", response_code: 0, amount: 12500, buy_order: "BUY-1",
    session_id: "SESSION-1", authorization_code: "AUTH", payment_type_code: "VD"
  } });
  assert.equal(state.sandbox.reconcileWebpayTransaction_("TOKEN-1").status, "confirmed");
  assert.deepEqual(statuses(state), ["confirmed", "confirmed"]);
});

for (const specialOrder of ["__proto__", "constructor"]) {
  test(`prototype-free reconciliation treats ${specialOrder} as ordinary order data`, () => {
    const state = harness({ transactionStatus: "confirmed", paymentStatus: "pending" });
    state.transactions.rows[1][1] = specialOrder;
    state.payments.rows[1][1] = specialOrder;
    state.payments.appendRow(["OTHER-PAY", "OTHER-ORDER", "2026-09-09 10:00:00", "cash", 1, "confirmed", ""]);
    const context = state.sandbox.buildWebpayReconciliationContext_();
    assert.equal(Object.getPrototypeOf(context.paymentsById), null);
    assert.equal(Object.getPrototypeOf(context.transactionsByToken), null);
    assert.equal(Object.getPrototypeOf(context.transactionsByOrder), null);
    assert.equal(context.transactionsByOrder[specialOrder].length, 1);
    assert.equal(state.sandbox.reconcileWebpayOrder_(specialOrder, false), "confirmed");
    const payments = state.sandbox.getLatestPaymentsMap_();
    assert.equal(Object.getPrototypeOf(payments), null);
    assert.equal(payments[specialOrder].paymentStatus, "confirmed");
    assert.equal(payments[specialOrder].amount, 12500);
  });
}

function transferHarness() {
  const state = harness();
  state.transactions.rows.splice(1);
  state.payments.rows.splice(1);
  Object.assign(state.scriptProperties, {
    TRANSFER_BANK: "Banco de prueba",
    TRANSFER_ACCOUNT_TYPE: "Vista",
    TRANSFER_ACCOUNT_NUMBER: "001234",
    TRANSFER_HOLDER: "Titular de prueba",
    TRANSFER_HOLDER_RUT: "RUT de prueba"
  });
  return state;
}

function postRaw(state, payload) {
  return JSON.parse(state.sandbox.doPost({ postData: { contents: JSON.stringify(payload) } }).text);
}

function postTransfer(state, payload) {
  if (payload.installationId === "ADMIN" && payload.sessionToken === undefined) {
    state.adminSession ||= postRaw(state, {
      action: "signInAdmin", installationId: "ADMIN", pin: state.scriptProperties.ADMIN_PIN
    }).sessionToken;
    payload = { ...payload, sessionToken: state.adminSession };
  }
  return postRaw(state, payload);
}

function createTransferOrder(state, orderNumber = "PED-12345", overrides = {}) {
  return postTransfer(state, {
    action: "createTransferOrder",
    order: {
      pedido_numero: orderNumber,
      items: [{ productId: 1, quantity: 1, proteins: ["Pollo"], bases: ["Palta"], vegetables: ["Choclo"] }],
      expectedTotal: 3500,
      nombre_usuario: "Cliente",
      ...overrides
    }
  });
}

function verifyTransfer(state, changes = {}) {
  return postTransfer(state, {
    action: "verifyTransferAndPrepare", orderNumber: "PED-12345", installationId: "ADMIN",
    proofReceived: true, receivedAmount: 3500, bankReference: "00ab-1", ...changes
  });
}

test("checkout saves the order once before returning transfer instructions", () => {
  const state = transferHarness();
  const getDetails = () => JSON.parse(state.sandbox.doGet({
    parameter: { action: "transferDetails", orderNumber: "PED-12345" }
  }).text);
  assert.equal(getDetails().success, false);
  assert.equal(createTransferOrder(state).transferCheckout, true);
  assert.equal(createTransferOrder(state).success, true);
  assert.equal(state.orders.rows.length, 3);
  assert.equal(state.orders.rows[2][7], "pending_review");
  assert.equal(getDetails().account.accountNumber, "001234");
  assert.equal(getDetails().amount, 3500);
  assert.equal(verifyTransfer(state).success, true);
  assert.equal(getDetails().success, false);
});

test("a web app needs no active sheet and refuses writes without its configured spreadsheet", () => {
  const state = transferHarness();
  state.sandbox.SpreadsheetApp.getActiveSpreadsheet = () => { throw new Error("No active sheet"); };
  assert.equal(createTransferOrder(state).success, true);
  delete state.scriptProperties.ORDERS_SPREADSHEET_ID;
  const response = createTransferOrder(state, "PED-22222");
  assert.equal(response.success, false);
  assert.match(response.message, /ORDERS_SPREADSHEET_ID/);
  assert.equal(state.orders.rows.length, 3);
});

test("missing bank settings block new orders and old clients cannot create Webpay orders", () => {
  const state = transferHarness();
  delete state.scriptProperties.TRANSFER_ACCOUNT_NUMBER;
  assert.equal(createTransferOrder(state).success, false);
  assert.equal(postTransfer(state, { pedido_numero: "PED-12345", total_pagado: 12500 }).success, false);
  assert.equal(postTransfer(state, { action: "createWebpayTransaction", orderNumber: "ORDER-1" }).success, false);
  assert.equal(state.orders.rows.length, 2);
});

test("unverified orders stay in review and cannot use the legacy preparation or payment actions", () => {
  const state = transferHarness();
  createTransferOrder(state);
  for (const changes of [
    { proofReceived: false }, { proofReceived: "true" }, { receivedAmount: 3499 },
    { bankReference: "" }, { installationId: "CLIENT" }
  ]) {
    assert.equal(verifyTransfer(state, changes).success, false);
  }
  for (const [action, fields] of [
    ["registerPayment", { paymentMethod: "cash" }],
    ["registerPayment", { paymentMethod: "transfer" }],
    ["confirmTransfer", {}],
    ["reportTransfer", {}],
    ["updateOrderStatus", { newStatus: "accepted" }],
    ["updateOrderStatus", { newStatus: "preparing" }]
  ]) {
    assert.equal(postTransfer(state, { action, orderNumber: "PED-12345", installationId: "ADMIN", ...fields }).success, false);
  }
  assert.equal(state.orders.rows[2][7], "pending_review");
  assert.equal(state.payments.rows.length, 1);
});

test("manual verification starts preparation once and prevents reusing a bank operation", () => {
  const state = transferHarness();
  createTransferOrder(state);
  createTransferOrder(state, "PED-22222");
  assert.equal(verifyTransfer(state).status, "preparing");
  assert.equal(verifyTransfer(state, { bankReference: "00 AB-1" }).status, "preparing");
  assert.equal(state.payments.rows.length, 2);
  assert.equal(state.orders.rows[2][7], "preparing");
  assert.equal(verifyTransfer(state, { orderNumber: "PED-22222" }).success, false);
  assert.equal(state.orders.rows[3][7], "pending_review");
});

test("a retry after a partial write completes preparation with the recorded payment", () => {
  const state = transferHarness();
  createTransferOrder(state);
  const getRange = state.orders.getRange.bind(state.orders);
  state.orders.getRange = (...args) => {
    const range = getRange(...args);
    if (args[0] === 3 && args[1] === 8) {
      range.setValues = () => { throw new Error("Failed to persist order status"); };
    }
    return range;
  };
  assert.equal(verifyTransfer(state).success, false);
  assert.equal(state.payments.rows.length, 2);
  assert.equal(state.orders.rows[2][7], "pending_review");
  state.orders.getRange = getRange;
  assert.equal(verifyTransfer(state).status, "preparing");
  assert.equal(state.payments.rows.length, 2);
});

test("an unpaid order can be rejected for a missing transfer and cannot be verified later", () => {
  const state = transferHarness();
  createTransferOrder(state);
  const response = postTransfer(state, {
    action: "rejectOrder", orderNumber: "PED-12345", installationId: "ADMIN", reason: "transfer_not_received"
  });
  assert.equal(response.status, "rejected");
  assert.equal(response.rejectionReason, "transfer_not_received");
  assert.equal(verifyTransfer(state).success, false);
  assert.equal(state.payments.rows.length, 1);
});

test("admin lists require an active device and cannot be read through GET", () => {
  const state = harness({ transactionStatus: "confirmed", paymentStatus: "confirmed" });
  for (const [action, field] of [["listOrders", "orders"], ["listPayments", "payments"]]) {
    const legacyRequest = state.sandbox.doGet({ parameter: { action, installationId: "ADMIN" } });
    assert.equal(JSON.parse(legacyRequest.text).success, false);
    for (const installationId of [undefined, "CLIENT", "INACTIVE"]) {
      const response = postTransfer(state, { action, installationId });
      assert.equal(response.success, false);
      assert.equal(response[field], undefined);
    }
    assert.equal(state.orders.reads, 0);
    assert.equal(state.payments.reads, 0);
    assert.equal(state.transactions.reads, 0);
  }
  assert.equal(postRaw(state, { action: "signInAdmin", installationId: "INACTIVE", pin: state.scriptProperties.ADMIN_PIN }).code, "DEVICE_NOT_AUTHORIZED");
  assert.equal(postRaw(state, { action: "listOrders", installationId: "ADMIN" }).code, "ADMIN_SESSION_REQUIRED");
  assert.equal(postTransfer(state, { action: "listOrders", installationId: "ADMIN" }).orders.length, 1);
  assert.equal(postTransfer(state, { action: "listPayments", installationId: "ADMIN" }).payments.length, 1);
});

test("transfer pricing uses server products, extras and quantities", () => {
  const state = transferHarness();
  const receipt = createTransferOrder(state, "PED-MIXED", {
    items: [
      { productId: 1, quantity: 2, proteins: ["Pollo", "Camarón"], bases: ["Palta", "Queso crema"], vegetables: ["Choclo", "Cebollín"] },
      { productId: 2, quantity: 1, proteins: [], bases: ["Queso crema", "Palta"], vegetables: [] },
      { productId: 3, quantity: 1, proteins: [], bases: [], vegetables: [] },
      { productId: 4, quantity: 1, proteins: ["Palmito"], bases: [], vegetables: ["Ciboulette"] }
    ],
    expectedTotal: 29000,
    total_pagado: 1,
    cantidad_total: 1,
    productos: "Resumen de cliente"
  });
  assert.equal(receipt.amount, 29000);
  assert.equal(receipt.quantity, 5);
  assert.match(receipt.products, /Handroll x2.*SushiBurger x1.*Bases incluidas.*SushiPleto x1.*Gohan x1/);
  assert.deepEqual(state.orders.rows[2].slice(2, 5), [receipt.products, 5, 29000]);
});

test("invalid totals, products, quantities and selections leave the sheet untouched", () => {
  const state = transferHarness();
  const item = { productId: 1, quantity: 1, proteins: [], bases: [], vegetables: [] };
  assert.equal(createTransferOrder(state, "PED-12345", { expectedTotal: 1 }).success, false);
  assert.equal(createTransferOrder(state, "PED-12345", { items: undefined }).success, false);
  for (const overrides of [
    { productId: 999 }, { quantity: 0 }, { proteins: ["Pollo", "Pollo"] }, { bases: ["Queso rallado"] }
  ]) {
    assert.equal(createTransferOrder(state, "PED-12345", { items: [{ ...item, ...overrides }] }).success, false);
  }
  assert.equal(state.orders.writes, 0);
});

test("formula-shaped customer names are written as literal text and retry cleanly", () => {
  const state = transferHarness();
  const customerName = "=1+1";
  const overrides = { nombre_usuario: customerName };
  assert.equal(createTransferOrder(state, "PED-12345", overrides).success, true);
  assert.equal(state.orders.appendedRows[0][6], "'" + customerName);
  assert.equal(state.orders.rows[2][6], customerName);
  assert.equal(createTransferOrder(state, "PED-12345", overrides).success, true);
  assert.equal(state.orders.appendedRows.length, 1);
});

test("a structured order proceeds from transfer review through delivery", () => {
  const state = transferHarness();
  const orderNumber = "PED-12345";
  const status = () => JSON.parse(state.sandbox.doGet({
    parameter: { orderNumber }
  }).text);
  assert.equal(createTransferOrder(state).success, true);
  assert.equal(status().status, "pending_review");
  assert.equal(verifyTransfer(state).status, "preparing");
  for (const newStatus of ["ready_for_pickup", "delivered"]) {
    assert.equal(postTransfer(state, {
      action: "updateOrderStatus", orderNumber, installationId: "ADMIN", newStatus
    }).success, true);
  }
  assert.equal(status().status, "delivered");
  assert.equal(status().paymentStatus, "confirmed");
  assert.equal(status().paymentMethod, "transfer");
});

test("admin sessions require the real PIN and stop working after logout, revocation or expiry", () => {
  const state = transferHarness();
  const signIn = () => postRaw(state, { action: "signInAdmin", installationId: "ADMIN", pin: state.scriptProperties.ADMIN_PIN });
  const access = (sessionToken, action = "listOrders") => postRaw(state, { action, installationId: "ADMIN", sessionToken });
  assert.equal(access(undefined, "verifyTransferAndPrepare").code, "ADMIN_SESSION_REQUIRED");
  assert.equal(postRaw(state, { action: "signInAdmin", installationId: "ADMIN", pin: "11111111" }).success, false);
  const session = signIn();
  assert.equal(session.success, true);
  assert.equal(access(session.sessionToken).success, true);
  assert.equal(access(session.sessionToken, "signOutAdmin").success, true);
  assert.equal(access(session.sessionToken).success, false);
  const second = signIn();
  state.adminDevices.rows[1][2] = false;
  assert.equal(access(second.sessionToken).success, false);
  state.adminDevices.rows[1][2] = true;
  const key = Object.keys(state.scriptProperties).find(key => key.startsWith("admin_session_"));
  const expired = JSON.parse(state.scriptProperties[key]);
  expired.expiresAt = 1;
  state.scriptProperties[key] = JSON.stringify(expired);
  assert.equal(access(second.sessionToken).success, false);
});

test("active orders survive the recent history limit", () => {
  const state = transferHarness();
  createTransferOrder(state, "PED-EARLY");
  for (let i = 0; i < 51; i++) {
    state.orders.appendRow(["HIST-" + i, "now", "Handroll", 1, 3500, "", "Cliente de prueba", "delivered"]);
  }
  const response = postTransfer(state, { action: "listOrders", installationId: "ADMIN" });
  assert.equal(response.orders.find(order => order.orderNumber === "PED-EARLY").status, "pending_review");
  assert.equal(response.orders.filter(order => order.status === "delivered").length, 50);
});

test("a retried transfer survives a price change while unsubmitted carts require a new confirmation", () => {
  const state = transferHarness();
  assert.equal(createTransferOrder(state).amount, 3500);
  state.sandbox.DEFAULT_MENU_.products[0].price = 4500;
  assert.equal(createTransferOrder(state).amount, 3500);
  const newNumber = "PED-22222";
  const quote = createTransferOrder(state, newNumber);
  assert.deepEqual(quote.unitPrices, [4500]);
  assert.equal(quote.code, "PRICE_CHANGED");
  assert.equal(state.orders.appendedRows.length, 1);
  assert.equal(createTransferOrder(state, newNumber, { expectedTotal: 4500 }).amount, 4500);
  assert.equal(state.orders.appendedRows.length, 2);
});

test("transfer accepted, ready and delivered statuses send queued notifications with retry", () => {
  const state = transferHarness();
  assert.equal(createTransferOrder(state, "PED-12345", { fcm_token: "MOCK-FCM" }).success, true);
  assert.equal(verifyTransfer(state).status, "preparing");
  const sent = [];
  let connected = false;
  state.sandbox.sendOrderStatusNotification_ = (number, status, token) => {
    if (!connected) throw new Error("Unavailable in test");
    sent.push([number, status, token]);
  };
  state.sandbox.dispatchOrderNotifications();
  assert.equal(sent.length, 0);
  const queue = JSON.parse(state.orders.rows[2][13]);
  assert.equal(queue[0].attempts, 1);
  queue[0].retryAt = 0;
  state.orders.rows[2][13] = JSON.stringify(queue);
  connected = true;
  for (const newStatus of ["ready_for_pickup", "delivered"]) {
    assert.equal(postTransfer(state, {
      action: "updateOrderStatus", orderNumber: "PED-12345", installationId: "ADMIN", newStatus
    }).success, true);
  }
  for (let tick = 0; tick < 4; tick++) state.sandbox.dispatchOrderNotifications();
  assert.deepEqual(sent.map(item => item[1]), ["preparing", "ready_for_pickup", "delivered"]);
  assert.equal(state.orders.rows[2][13], "");
  const response = postRaw(state, { action: "listOrderStatuses", orderNumbers: ["PED-12345", "PED-XXXXX"] });
  assert.equal(response.orders.length, 1);
  assert.equal(response.orders[0].status, "delivered");
  assert.equal(response.orders[0].paymentStatus, "confirmed");
  assert.equal(response.orders[0].paymentMethod, "transfer");
});

test("cash counts all confirmed payments today independently of the history limit", () => {
  const state = transferHarness();
  for (let i = 0; i < 101; i++) {
    state.payments.appendRow(["PAY-" + i, "PED-" + i, "2026-09-08 00:00:00", "transfer", 4500, "confirmed", ""]);
  }
  state.payments.appendRow(["YESTERDAY", "ORDER-1", "2026-09-07", "transfer", 4500, "confirmed", ""]);
  state.payments.appendRow(["REPORTED", "ORDER-1", "2026-09-08 00:00:00", "transfer", 1000, "reported", ""]);
  const result = postTransfer(state, { action: "listPayments", installationId: "ADMIN" });
  assert.equal(result.payments.length, 100);
  assert.deepEqual(result.todayTotals, { count: 101, amount: 454500, cash: 0, transfer: 454500, webpay: 0 });
});

test("notification rotation requires the per-order key or possession of a legacy token", () => {
  const state = transferHarness();
  const key = randomUUID();
  createTransferOrder(state, "PED-12345", { notificationKey: key, fcm_token: "initial" });
  createTransferOrder(state, "PED-54321", { fcm_token: "previous" });
  const refresh = (key, previousToken) => postRaw(state, {
    action: "refreshOrderNotifications", token: "new", previousToken,
    orders: [{number: "PED-12345", key}, {number: "PED-54321", key: ""}]
  });
  refresh(randomUUID(), "initial");
  assert.equal(state.orders.rows[2][8], "initial");
  assert.equal(state.orders.rows[3][8], "previous");
  refresh(key, "previous");
  assert.equal(state.orders.rows[2][8], "new");
  assert.equal(state.orders.rows[3][8], "new");
  verifyTransfer(state);
  assert.equal(state.orders.rows[2][14], state.sandbox.sha256_(key));
});

function changeMenu(state, overrides = {}) {
  const menu = JSON.parse(state.sandbox.doGet({parameter: {action: "menu"}}).text).menu;
  menu.prices = Object.fromEntries(menu.products.map(product => [product.id, product.price]));
  return postTransfer(state, { action: "updateMenu", installationId: "ADMIN", menu: {...menu, ...overrides} });
}

test("closing stops new orders, keeps retries, and allows preparing accepted transfers", () => {
  const state = transferHarness();
  assert.equal(createTransferOrder(state).minutes, 5);
  assert.equal(postRaw(state, {action: "updateMenu", menu: {enabled: false}}).code, "ADMIN_SESSION_REQUIRED");
  assert.equal(changeMenu(state, {enabled: false}).menu.open, false);
  assert.equal(createTransferOrder(state, "PED-OTHER").code, "ORDER_NOT_SAVED");
  assert.equal(createTransferOrder(state).amount, 3500);
  assert.equal(verifyTransfer(state).status, "preparing");
  assert.equal(changeMenu(state, {enabled: true}).menu.open, true);
  assert.equal(createTransferOrder(state, "PED-OTHER").minutes, 10);
  assert.equal(state.orders.appendedRows.length, 2);
});

test("stock and new pricing apply only to new orders and cannot overwrite a newer revision", () => {
  const state = transferHarness();
  assert.equal(createTransferOrder(state).success, true);
  assert.equal(changeMenu(state, {unavailable: ["Pollo"]}).success, true);
  assert.equal(changeMenu(state, {revision: 0}).success, false);
  assert.equal(createTransferOrder(state, "PED-STOCK").code, "ORDER_NOT_SAVED");
  assert.equal(changeMenu(state, {disabledProducts: [1], unavailable: []}).success, true);
  assert.equal(createTransferOrder(state, "PED-STOCK").code, "ORDER_NOT_SAVED");
  assert.equal(changeMenu(state, {disabledProducts: [], prices: {1:4500, 2:5500, 3:5000, 4:6500}}).success, true);
  assert.equal(createTransferOrder(state, "PED-STOCK").amount, 4500);
  assert.equal(createTransferOrder(state).amount, 3500);
});

test("daily hours use the business timezone, including shifts crossing midnight", () => {
  const state = transferHarness();
  state.sandbox.localDate_ = () => "00:30";
  assert.equal(changeMenu(state, {start: "12:00", end: "20:00"}).menu.open, false);
  assert.equal(changeMenu(state, {start: "21:00", end: "01:00"}).menu.open, true);
  assert.equal(changeMenu(state, {start: "25:00", end: "18:00"}).success, false);
  state.sandbox.localDate_ = () => "01:00";
  assert.equal(createTransferOrder(state).code, "ORDER_NOT_SAVED");
});

test("daily, calendar week and monthly sales include only confirmed payments, with product counts", () => {
  const state = transferHarness();
  createTransferOrder(state);
  verifyTransfer(state);
  for (const [date, amount] of [["2026-09-07", 1000], ["2026-09-06", 2500], ["2026-08-31", 500]]) {
    state.payments.appendRow([date, "OTHER", date, "transfer", amount, "confirmed"]);
  }
  state.payments.appendRow(["X", "OTHER", "2026-09-08", "transfer", 10000, "reported"]);
  const read = (period, offset = 0) => postTransfer(state, {action: "salesReport", installationId: "ADMIN", period, offset}).report;
  assert.equal(read("day").totals.amount, 3500);
  assert.equal(read("week").totals.amount, 4500);
  assert.equal(read("month").totals.amount, 7000);
  assert.equal(read("month", -1).totals.amount, 500);
  assert.equal(read("week").products.Handroll, 1);
  assert.equal(postRaw(state, {action: "salesReport"}).code, "ADMIN_SESSION_REQUIRED");
});

test("daily close guards against late payments and repeats a snapshot only once", () => {
  const state = transferHarness();
  const read = () => postTransfer(state, {action: "salesReport", installationId: "ADMIN", period: "day", offset: 0}).report;
  const close = revision => postTransfer(state, {action: "closeCash", installationId: "ADMIN", revision});
  const before = read();
  createTransferOrder(state);
  verifyTransfer(state);
  assert.equal(close(before.revision).success, false);
  const today = read();
  assert.ok(close(today.revision).report.closedAt);
  assert.ok(close(today.revision).report.closedAt);
  assert.equal(state.sandbox.ordersSpreadsheet_().getSheetByName("CIERRES_CAJA").getLastRow(), 2);
  state.payments.appendRow(["LATE", "OTHER", "2026-09-08", "transfer", 1000, "confirmed"]);
  assert.equal(read().previousClose, true);
  assert.equal(close(read().revision).report.totals.amount, 4500);
  assert.equal(state.sandbox.ordersSpreadsheet_().getSheetByName("CIERRES_CAJA").getLastRow(), 3);
});

test("settings protect the account, recheck PIN, prevent stale edits and keep pending recipients stable", () => {
  const state = transferHarness();
  const installationId = "ADMIN";
  const pin = state.scriptProperties.ADMIN_PIN;
  assert.equal(postRaw(state, {action:"getSettings", installationId}).code, "ADMIN_SESSION_REQUIRED");
  const config = postTransfer(state, {action:"getSettings", installationId});
  assert.equal(config.devices.length, 2);
  const save = {action:"saveBank", installationId, pin, revision:config.revision, account:{...config.account, bank:"Otro banco de prueba"}};
  assert.equal(postTransfer(state, {...save, pin:"00000000"}).success, false);
  const updated = postTransfer(state, save);
  assert.equal(updated.account.bank, save.account.bank);
  assert.equal(postTransfer(state, save).success, false);
  assert.equal(createTransferOrder(state).success, true);
  assert.equal(postTransfer(state, {...save, revision:updated.revision, account:config.account}).success, false);
  assert.equal(state.scriptProperties.TRANSFER_BANK, save.account.bank);
  assert.equal(verifyTransfer(state).success, true);
  assert.equal(postTransfer(state, {...save, revision:updated.revision, account:config.account}).success, true);
});

test("revoking a device invalidates its session even if the device is enabled again", () => {
  const state = transferHarness();
  const installationId = "ADMIN", pin = state.scriptProperties.ADMIN_PIN;
  const config = postTransfer(state, {action:"getSettings", installationId});
  const id = randomUUID();
  const edit = {action:"setDevice", installationId, pin, id, label:"Caja", revision:config.revision, active:true};
  assert.equal(postTransfer(state, {...edit, id:installationId, active:false}).success, false);
  const added = postTransfer(state, edit);
  assert.equal(added.devices.length, 3);
  const session = postRaw(state, {action:"signInAdmin", installationId:id, pin});
  const list = () => postRaw(state, {action:"listOrders", installationId:id, sessionToken:session.sessionToken});
  assert.equal(list().success, true);
  const removed = postTransfer(state, {...edit, revision:added.revision, active:false});
  assert.equal(list().success, false);
  assert.equal(postTransfer(state, {...edit, revision:removed.revision}).success, true);
  assert.equal(list().success, false);
});

test("cart limits and updated extra prices require explicit customer reconfirmation", () => {
  const state = transferHarness();
  const item = {productId:1, quantity:100, proteins:["Pollo", "Carne"], bases:[], vegetables:[]};
  assert.equal(createTransferOrder(state, "PED-LIMIT", {items:[{...item, quantity:101}]}).code, "ORDER_NOT_SAVED");
  assert.equal(createTransferOrder(state, "PED-LIMIT", {items:Array(101).fill(item)}).code, "ORDER_NOT_SAVED");
  assert.equal(changeMenu(state, {proteinExtra:1500}).success, true);
  const newPrice = createTransferOrder(state, "PED-LIMIT", {items:[item], expectedTotal:450000});
  assert.equal(newPrice.code, "PRICE_CHANGED");
  assert.equal(newPrice.amount, 500000);
  assert.equal(newPrice.menu.proteinExtra, 1500);
  assert.equal(state.orders.writes, 0);
  assert.equal(createTransferOrder(state, "PED-LIMIT", {items:[item], expectedTotal:newPrice.amount}).success, true);
});

test("an admin session revoked while waiting for the order lock cannot confirm a transfer", () => {
  const state = transferHarness();
  createTransferOrder(state);
  assert.equal(postTransfer(state, {action:"listOrders", installationId:"ADMIN"}).success, true);
  const getLock = state.sandbox.LockService.getScriptLock;
  state.sandbox.LockService.getScriptLock = () => {
    const lock = getLock();
    const wait = lock.waitLock;
    lock.waitLock = () => {
      wait();
      state.adminDevices.rows[1][2] = false;
    };
    return lock;
  };
  assert.equal(verifyTransfer(state).code, "ADMIN_SESSION_REQUIRED");
  assert.equal(state.payments.appendedRows.length, 0);
  assert.equal(state.orders.rows[2][7], "pending_review");
});

let passed = 0;
for (const { name, operation } of tests) {
  try {
    operation();
    passed += 1;
    console.log(`ok - ${name}`);
  } catch (error) {
    console.error(`not ok - ${name}`);
    throw error;
  }
}
console.log(`Total: ${tests.length}; Passed: ${passed}; Failed: ${tests.length - passed}`);
