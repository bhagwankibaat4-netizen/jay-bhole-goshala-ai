'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('crypto');

const {
  computeWebhookEventKey,
  guardAndRecordWebhookReplay,
  createRazorpayDynamicQrCode,
  verifyPaymentStatusWithRazorpayApi
} = require('./donation-v2-services.js');

const {
  sanitizeDonationInput,
  computeRazorpayPaymentSignature,
  createDonationOrderHandler,
  verifyDonationPaymentHandler,
  createRazorpayWebhookHandler,
  checkDonationPaymentStatusHandler
} = require('./donations-payments.js');

function createMockRes() {
  return {
    statusCode: 200,
    headers: {},
    body: null,
    set(key, value) {
      this.headers[key] = value;
    },
    status(code) {
      this.statusCode = code;
      return this;
    },
    json(payload) {
      this.body = payload;
      return this;
    },
    send(payload) {
      this.body = payload;
      return this;
    }
  };
}

function createV2InMemoryStore() {
  const donations = new Map();
  const transactions = new Map();
  const paymentOrders = new Map();
  const receipts = new Map();
  const donationReceipts = new Map();
  const webhookEvents = new Map();
  const audits = [];
  let seq = 1;

  return {
    donations,
    transactions,
    paymentOrders,
    receipts,
    donationReceipts,
    webhookEvents,
    audits,
    async findDonationByIdempotencyKey(key) {
      for (const [id, data] of donations.entries()) {
        if (data.idempotencyKey === key) return { id, ...data };
      }
      return null;
    },
    async findDonationByOrderId(orderId) {
      for (const [id, data] of donations.entries()) {
        if (data.orderId === orderId) return { id, ...data };
      }
      return null;
    },
    async findDonationByPaymentId(paymentId) {
      for (const [id, data] of donations.entries()) {
        if (data.paymentId === paymentId) return { id, ...data };
      }
      return null;
    },
    async findDonationByQrId(qrId) {
      for (const [id, data] of donations.entries()) {
        if (data.qrId === qrId) return { id, ...data };
      }
      return null;
    },
    async getDonationById(id) {
      const d = donations.get(id);
      return d ? { id, ...d } : null;
    },
    async hasProcessedWebhookEvent(eventKey) {
      return webhookEvents.get(eventKey) || false;
    },
    async markWebhookEventProcessed(eventKey, meta) {
      webhookEvents.set(eventKey, { eventKey, ...meta });
    },
    async createPendingDonationAndTransaction({ donationData, transactionData }) {
      const donId = `don_v2_${seq}`;
      const txId = `tx_v2_${seq}`;
      seq += 1;
      donations.set(donId, { ...donationData, verifiedAt: null, verifiedBy: '' });
      transactions.set(txId, { ...transactionData, entityId: donId });
      if (donationData.orderId) {
        paymentOrders.set(donationData.orderId, { orderId: donationData.orderId, donationId: donId, status: 'CREATED' });
      }
      audits.push({ action: 'CREATE_DONATION', donationId: donId });
      return { donationId: donId, transactionId: txId };
    },
    async markDonationVerifiedAndIssueReceipt({ donationId, receiptNumber, paymentId, orderId, paymentMode, actorUid }) {
      const cur = donations.get(donationId);
      if (!cur) return null;
      const rcpt = cur.receiptNumber || receiptNumber || `JBGS-RCPT-${donationId}`;
      donations.set(donationId, {
        ...cur,
        paymentStatus: 'VERIFIED_SUCCESS',
        transactionStatus: 'SUCCESS',
        paymentId: paymentId || cur.paymentId,
        razorpayPaymentId: paymentId || cur.paymentId,
        orderId: orderId || cur.orderId,
        razorpayOrderId: orderId || cur.orderId,
        receiptNumber: rcpt,
        verifiedBy: actorUid
      });
      const receiptDoc = {
        receiptNumber: rcpt,
        donationId,
        donorUid: cur.donorUid,
        donorName: cur.anonymous ? 'गुप्त दाता / Anonymous Donor' : cur.donorName,
        amountInr: cur.amountInr,
        paymentMode: paymentMode || cur.paymentMode,
        paymentId
      };
      receipts.set(donationId, receiptDoc);
      donationReceipts.set(donationId, receiptDoc);
      if (orderId || cur.orderId) {
        paymentOrders.set(orderId || cur.orderId, { donationId, status: 'PAID' });
      }
      audits.push({ action: 'VERIFY_PAYMENT', donationId, actorUid });
      return { donationId, receiptNumber: rcpt };
    },
    async markDonationFailed({ donationId, paymentId, orderId, failureReason, actorUid }) {
      const cur = donations.get(donationId);
      if (!cur) return null;
      donations.set(donationId, {
        ...cur,
        paymentStatus: 'FAILED',
        transactionStatus: 'FAILED',
        paymentId: paymentId || cur.paymentId,
        orderId: orderId || cur.orderId,
        failureReason
      });
      audits.push({ action: 'PAYMENT_FAILED', donationId, actorUid });
      return { donationId, status: 'FAILED' };
    },
    async markDonationCancelled({ donationId, orderId, failureReason, actorUid }) {
      const cur = donations.get(donationId);
      if (!cur) return null;
      donations.set(donationId, {
        ...cur,
        paymentStatus: 'CANCELLED',
        transactionStatus: 'CANCELLED',
        failureReason
      });
      if (orderId || cur.orderId) {
        paymentOrders.set(orderId || cur.orderId, { donationId, status: 'CANCELLED' });
      }
      audits.push({ action: 'PAYMENT_CANCELLED', donationId, actorUid });
      return { donationId, status: 'CANCELLED' };
    }
  };
}

test('sanitizeDonationInput supports optional donorName and SHED_MAINTENANCE purpose while rejecting invalid requireDonorName', () => {
  const optRes = sanitizeDonationInput({
    amountInr: 51,
    donorName: '',
    donorPhone: '',
    purpose: 'SHED_MAINTENANCE',
    idempotencyKey: 'idem_opt_123456'
  });
  assert.equal(optRes.valid, true);
  assert.equal(optRes.data.donorName, 'गौसेवक / Donor');
  assert.equal(optRes.data.purpose, 'SHED_MAINTENANCE');

  const strictRes = sanitizeDonationInput({
    amountInr: 101,
    donorName: '',
    requireDonorName: true,
    idempotencyKey: 'idem_strict_12345'
  });
  assert.equal(strictRes.valid, false);
});

test('Dynamic QR creation succeeds when Razorpay QR endpoint returns 200 and falls back gracefully when unavailable', async () => {
  const qrOk = await createRazorpayDynamicQrCode({
    fetchImpl: async () => ({
      ok: true,
      status: 200,
      text: async () =>
        JSON.stringify({
          id: 'qr_Test12345',
          image_url: 'https://rzp.io/i/qr_test.png',
          qr_code: 'upi://pay?pa=rzp@icici&am=1.00&cu=INR'
        })
    }),
    keyId: 'rzp_test_key',
    keySecret: 'rzp_test_sec',
    amountPaise: 100,
    receiptNumber: 'JBGS-RCPT-1',
    purpose: 'GAU_SEVA',
    donorUid: 'u1'
  });
  assert.equal(qrOk.created, true);
  assert.equal(qrOk.dynamicQrEnabled, true);
  assert.equal(qrOk.qrId, 'qr_Test12345');

  const qrFallback = await createRazorpayDynamicQrCode({
    fetchImpl: async () => ({
      ok: false,
      status: 400,
      text: async () => JSON.stringify({ error: { description: 'QR feature not enabled' } })
    }),
    keyId: 'rzp_test_key',
    keySecret: 'rzp_test_sec',
    amountPaise: 100,
    receiptNumber: 'JBGS-RCPT-2',
    purpose: 'GAU_SEVA',
    donorUid: 'u1'
  });
  assert.equal(qrFallback.created, false);
  assert.equal(qrFallback.dynamicQrEnabled, false);
  assert.equal(qrFallback.fallbackToCheckout, true);
});

test('₹1 Razorpay Test Order + HMAC + Razorpay API double-verification + Cancel & Status Sync flows', async () => {
  const store = createV2InMemoryStore();
  const keyId = 'rzp_test_12345';
  const keySecret = 'rzp_test_secret_67890';

  const createHandler = createDonationOrderHandler({
    logger: { info() {}, warn() {}, error() {} },
    verifyIdTokenFn: async () => ({ uid: 'donor_v2', name: 'भक्त' }),
    verifyAppCheckFn: async () => ({ appId: 'app-1' }),
    getRazorpayCredentials: () => ({ keyId, keySecret }),
    fetchImpl: async (url) => {
      if (url.endsWith('/v1/orders')) {
        return {
          ok: true,
          status: 200,
          text: async () => JSON.stringify({ id: 'order_Re_100', amount: 100, currency: 'INR' })
        };
      }
      return {
        ok: true,
        status: 200,
        text: async () =>
          JSON.stringify({
            id: 'qr_Re_100',
            image_url: 'https://rzp.io/i/qr_1rs.png',
            qr_code: 'upi://pay?pa=rzp@icici&am=1.00&cu=INR'
          })
      };
    },
    store
  });

  const orderRes = createMockRes();
  await createHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer tok', 'x-firebase-appcheck': 'eyJ.ac.tok' },
      body: {
        amountInr: 1,
        donorName: '',
        donorPhone: '',
        purpose: 'GAU_SEVA',
        requestDynamicQr: true,
        idempotencyKey: 'rzp_1rs_test_order_1'
      }
    },
    orderRes
  );
  assert.equal(orderRes.statusCode, 200);
  assert.equal(orderRes.body.amountPaise, 100);
  assert.equal(orderRes.body.dynamicQrEnabled, true);
  assert.equal(orderRes.body.qrId, 'qr_Re_100');

  const donId = orderRes.body.donationId;
  const sig = computeRazorpayPaymentSignature('order_Re_100', 'pay_Re_100', keySecret);

  // Tampered/Uncaptured remote payment MUST FAIL even if HMAC matches
  const verifyFailApi = verifyDonationPaymentHandler({
    logger: { info() {}, warn() {}, error() {} },
    verifyIdTokenFn: async () => ({ uid: 'donor_v2' }),
    verifyAppCheckFn: async () => ({ appId: 'app-1' }),
    getRazorpayCredentials: () => ({ keyId, keySecret }),
    fetchImpl: async () => ({
      ok: true,
      status: 200,
      text: async () => JSON.stringify({ id: 'pay_Re_100', order_id: 'order_Re_100', amount: 100, currency: 'INR', status: 'failed' })
    }),
    store
  });

  const failVerifyRes = createMockRes();
  await verifyFailApi(
    {
      method: 'POST',
      headers: { authorization: 'Bearer tok', 'x-firebase-appcheck': 'eyJ.ac.tok' },
      body: { donationId: donId, orderId: 'order_Re_100', paymentId: 'pay_Re_100', signature: sig }
    },
    failVerifyRes
  );
  assert.equal(failVerifyRes.statusCode, 400);
  assert.equal(store.donations.get(donId).paymentStatus, 'FAILED');
  assert.equal(store.donationReceipts.size, 0);

  // Now create second ₹1 order and test Cancel + Captured API verify
  const order2Res = createMockRes();
  await createHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer tok', 'x-firebase-appcheck': 'eyJ.ac.tok' },
      body: {
        amountInr: 1,
        donorName: 'टेस्ट दाता',
        purpose: 'SHED_MAINTENANCE',
        idempotencyKey: 'rzp_1rs_test_order_2'
      }
    },
    order2Res
  );
  const don2Id = order2Res.body.donationId;

  const verifyHandler = verifyDonationPaymentHandler({
    logger: { info() {}, warn() {}, error() {} },
    verifyIdTokenFn: async () => ({ uid: 'donor_v2' }),
    verifyAppCheckFn: async () => ({ appId: 'app-1' }),
    getRazorpayCredentials: () => ({ keyId, keySecret }),
    fetchImpl: async () => ({
      ok: true,
      status: 200,
      text: async () => JSON.stringify({ id: 'pay_Ok_100', order_id: 'order_Re_100', amount: 100, currency: 'INR', status: 'captured' })
    }),
    store
  });

  const cancelRes = createMockRes();
  await verifyHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer tok', 'x-firebase-appcheck': 'eyJ.ac.tok' },
      body: { donationId: don2Id, orderId: 'order_Re_100', paymentCancelled: true }
    },
    cancelRes
  );
  assert.equal(cancelRes.statusCode, 200);
  assert.equal(cancelRes.body.paymentStatus, 'CANCELLED');
  assert.equal(store.donations.get(don2Id).paymentStatus, 'CANCELLED');

  // Status Sync endpoint promotes pending/captured order cleanly
  const statusHandler = checkDonationPaymentStatusHandler({
    verifyIdTokenFn: async () => ({ uid: 'donor_v2' }),
    verifyAppCheckFn: async () => ({ appId: 'app-1' }),
    getRazorpayCredentials: () => ({ keyId, keySecret }),
    fetchImpl: async () => ({
      ok: true,
      status: 200,
      text: async () =>
        JSON.stringify({
          items: [{ id: 'pay_Synced_100', order_id: 'order_Re_100', amount: 100, currency: 'INR', status: 'captured' }]
        })
    }),
    store
  });

  const statusRes = createMockRes();
  await statusHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer tok', 'x-firebase-appcheck': 'eyJ.ac.tok' },
      body: { donationId: don2Id }
    },
    statusRes
  );
  assert.equal(statusRes.statusCode, 200);
  assert.equal(statusRes.body.verified, true);
  assert.equal(statusRes.body.paymentStatus, 'VERIFIED_SUCCESS');
  assert.equal(store.donationReceipts.has(don2Id), true);
});

test('Webhook Replay Protection blocks duplicate event delivery in paymentWebhookEvents and handles qr_code.credited', async () => {
  const store = createV2InMemoryStore();
  const webhookSecret = 'whsec_test_999999';
  await store.createPendingDonationAndTransaction({
    donationData: {
      donorUid: 'donor_qr',
      donorName: 'गौसेवक / Donor',
      amountInr: 101,
      paymentMode: 'RAZORPAY',
      orderId: 'order_Qr_101',
      qrId: 'qr_Live_101',
      idempotencyKey: 'idem_qr_101',
      paymentStatus: 'PENDING_VERIFICATION',
      receiptNumber: 'JBGS-RCPT-QR101'
    },
    transactionData: { payerUid: 'donor_qr', amountPaise: 10100, orderId: 'order_Qr_101' }
  });

  const payloadObj = {
    event: 'qr_code.credited',
    payload: {
      qr_code: { entity: { id: 'qr_Live_101', notes: { orderId: 'order_Qr_101' } } },
      payment: { entity: { id: 'pay_Qr_101', order_id: 'order_Qr_101', amount: 10100 } }
    }
  };
  const rawBody = JSON.stringify(payloadObj);
  const sig = crypto.createHmac('sha256', webhookSecret).update(rawBody).digest('hex');

  const webhookHandler = createRazorpayWebhookHandler({
    logger: { info() {}, warn() {}, error() {} },
    getWebhookSecret: () => webhookSecret,
    store
  });

  // First webhook delivery verifies & records in paymentWebhookEvents
  const res1 = createMockRes();
  await webhookHandler(
    {
      method: 'POST',
      headers: { 'x-razorpay-signature': sig, 'x-razorpay-event-id': 'evt_qr_unique_001' },
      rawBody,
      body: payloadObj
    },
    res1
  );
  assert.equal(res1.statusCode, 200);
  assert.equal(res1.body.receiptNumber, 'JBGS-RCPT-QR101');
  assert.equal(store.webhookEvents.has('rzp_evt_evt_qr_unique_001'), true);

  // Replay delivery with same event ID is strictly blocked as replay
  const res2 = createMockRes();
  await webhookHandler(
    {
      method: 'POST',
      headers: { 'x-razorpay-signature': sig, 'x-razorpay-event-id': 'evt_qr_unique_001' },
      rawBody,
      body: payloadObj
    },
    res2
  );
  assert.equal(res2.statusCode, 200);
  assert.equal(res2.body.replayBlocked, true);
});
