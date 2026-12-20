'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('crypto');
const {
  sanitizeDonationInput,
  computeRazorpayPaymentSignature,
  verifyRazorpayPaymentSignature,
  verifyRazorpayWebhookSignature,
  createDonationOrderHandler,
  verifyDonationPaymentHandler,
  createRazorpayWebhookHandler,
  createSubmitUpiOrManualDonationHandler,
  createReconcileOrRefundDonationHandler,
  createFirestorePaymentStore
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

function createInMemoryPaymentStore() {
  const donations = new Map();
  const transactions = new Map();
  const receipts = new Map();
  const audits = [];
  let seq = 1;

  return {
    donations,
    transactions,
    receipts,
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
    async findActiveDonationByProviderRef(providerRef, opts = {}) {
      const cleanRef = String(providerRef || '').trim().toUpperCase();
      if (!cleanRef) return null;
      const excludeId = String(opts.excludeDonationId || '').trim();
      let pendingMatch = null;
      for (const [id, data] of donations.entries()) {
        if (excludeId && id === excludeId) continue;
        if (data.archived === true) continue;
        const ref = String(data.paymentProviderRef || '').trim().toUpperCase();
        if (ref !== cleanRef) continue;
        const st = String(data.paymentStatus || '').toUpperCase();
        if (st === 'VERIFIED_SUCCESS') return { id, ...data };
        if (st === 'PENDING_VERIFICATION' && !pendingMatch) pendingMatch = { id, ...data };
      }
      return pendingMatch;
    },
    async getDonationById(id) {
      const data = donations.get(id);
      return data ? { id, ...data } : null;
    },
    async createPendingDonationAndTransaction({ donationData, transactionData }) {
      const donId = `don_${seq}`;
      const txId = `tx_${seq}`;
      seq += 1;
      donations.set(donId, { ...donationData });
      transactions.set(txId, { ...transactionData, entityId: donId });
      return { donationId: donId, transactionId: txId };
    },
    async markDonationVerifiedAndIssueReceipt({
      donationId,
      receiptNumber,
      paymentId,
      orderId,
      paymentMode,
      actorUid,
      reconciliationStatus = 'MATCHED',
      auditSummary
    }) {
      const cur = donations.get(donationId);
      if (!cur) return null;
      const finalRcpt = cur.receiptNumber || receiptNumber || `JBGS-RCPT-${donationId}`;
      donations.set(donationId, {
        ...cur,
        paymentStatus: 'VERIFIED_SUCCESS',
        transactionStatus: 'SUCCESS',
        reconciliationStatus,
        paymentId: paymentId || cur.paymentId,
        orderId: orderId || cur.orderId,
        receiptNumber: finalRcpt
      });
      receipts.set(donationId, {
        receiptNumber: finalRcpt,
        donationId,
        donorUid: cur.donorUid,
        donorName: cur.anonymous ? 'गुप्त दाता / Anonymous Donor' : cur.donorName,
        actualDonorName: cur.donorName,
        anonymous: Boolean(cur.anonymous),
        amountInr: cur.amountInr,
        paymentMode: paymentMode || cur.paymentMode,
        paymentId
      });
      audits.push({ action: 'VERIFY_PAYMENT', entityId: donationId, actorUid, summary: auditSummary });
      return { donationId, receiptNumber: finalRcpt };
    },
    async markDonationFailed({ donationId, paymentId, orderId, failureReason, actorUid }) {
      const cur = donations.get(donationId);
      if (!cur) return null;
      donations.set(donationId, {
        ...cur,
        paymentStatus: 'FAILED',
        transactionStatus: 'FAILED',
        reconciliationStatus: 'FAILED',
        paymentId: paymentId || cur.paymentId,
        orderId: orderId || cur.orderId,
        failureReason
      });
      audits.push({ action: 'PAYMENT_FAILED', entityId: donationId, actorUid, summary: failureReason });
      return { donationId, status: 'FAILED' };
    },
    async markDonationRefunded({ donationId, refundRef, refundReason, actorUid }) {
      const cur = donations.get(donationId);
      if (!cur) return null;
      donations.set(donationId, {
        ...cur,
        paymentStatus: 'REFUNDED',
        transactionStatus: 'REFUNDED',
        refundStatus: 'PROCESSED',
        reconciliationStatus: 'REFUNDED',
        refundRef,
        refundReason
      });
      audits.push({ action: 'REFUND', entityId: donationId, actorUid, summary: `${refundRef}: ${refundReason}` });
      return { donationId, status: 'REFUNDED' };
    }
  };
}

test('Sanitize Donation Input: validates preset & custom amounts, anonymous mode, email, and idempotencyKey', () => {
  const okAnon = sanitizeDonationInput({
    amountInr: 51,
    anonymous: true,
    donorEmail: 'bhakt@example.com',
    idempotencyKey: 'idem_1234567890'
  });
  assert.equal(okAnon.valid, true);
  assert.equal(okAnon.data.amountPaise, 5100);
  assert.equal(okAnon.data.anonymous, true);
  assert.equal(okAnon.data.donorName, 'गुप्त दाता / Anonymous Donor');

  const badAmount = sanitizeDonationInput({
    amountInr: 0,
    donorName: 'रमेश',
    idempotencyKey: 'idem_1234567890'
  });
  assert.equal(badAmount.valid, false);

  const badEmail = sanitizeDonationInput({
    amountInr: 501,
    donorName: 'रमेश',
    donorEmail: 'invalid-email',
    idempotencyKey: 'idem_1234567890'
  });
  assert.equal(badEmail.valid, false);
});

test('createDonationOrder: returns honest 412 MERCHANT_NOT_CONFIGURED when Razorpay secrets are missing', async () => {
  const store = createInMemoryPaymentStore();
  const handler = createDonationOrderHandler({
    logger: { info() {}, warn() {}, error() {} },
    verifyIdTokenFn: async () => ({ uid: 'donor_1', email: 'd@example.com' }),
    verifyAppCheckFn: async () => ({ appId: 'app-1' }),
    getRazorpayCredentials: () => ({ keyId: '', keySecret: '' }),
    store
  });

  const res = createMockRes();
  await handler(
    {
      method: 'POST',
      headers: {
        authorization: 'Bearer user-token',
        'x-firebase-appcheck': 'eyJ.app.check'
      },
      body: {
        amountInr: 1100,
        donorName: 'सुरेश शर्मा',
        donorPhone: '9876543210',
        purpose: 'GAU_SEVA',
        idempotencyKey: 'don_req_12345678'
      }
    },
    res
  );

  assert.equal(res.statusCode, 412);
  assert.equal(res.body.ok, false);
  assert.equal(res.body.error, 'MERCHANT_NOT_CONFIGURED');
  assert.equal(store.donations.size, 0, 'Must not fake a donation order without merchant config');
});

test('createDonationOrder + verifyDonationPayment: verifies Razorpay HMAC signature, protects anonymous privacy on receipt, and blocks duplicates', async () => {
  const store = createInMemoryPaymentStore();
  const keyId = 'rzp_test_key_id';
  const keySecret = 'rzp_test_secret_999';

  const createHandler = createDonationOrderHandler({
    logger: { info() {}, warn() {}, error() {} },
    verifyIdTokenFn: async () => ({ uid: 'donor_1', name: 'मोहन गुप्ता' }),
    verifyAppCheckFn: async () => ({ appId: 'app-1' }),
    getRazorpayCredentials: () => ({ keyId, keySecret }),
    fetchImpl: async () => ({
      ok: true,
      status: 200,
      text: async () => JSON.stringify({ id: 'order_RzP_1001', amount: 210000, currency: 'INR' })
    }),
    store
  });

  const reqOrder = {
    method: 'POST',
    headers: {
      authorization: 'Bearer user-token',
      'x-firebase-appcheck': 'eyJ.app.check'
    },
    body: {
      amountInr: 2100,
      donorName: 'मोहन गुप्ता',
      donorPhone: '9829011223',
      donorEmail: 'mohan@example.com',
      anonymous: true,
      purpose: 'GREEN_FODDER',
      idempotencyKey: 'don_unique_2100_key'
    }
  };

  // 1. Order created safely as PENDING_VERIFICATION (NEVER VERIFIED_SUCCESS yet)
  const orderRes = createMockRes();
  await createHandler(reqOrder, orderRes);
  assert.equal(orderRes.statusCode, 200);
  assert.equal(orderRes.body.ok, true);
  assert.equal(orderRes.body.orderId, 'order_RzP_1001');
  assert.equal(orderRes.body.keyId, keyId);
  assert.equal(JSON.stringify(orderRes.body).includes(keySecret), false, 'Never leak keySecret');
  const donId = orderRes.body.donationId;
  assert.equal(store.donations.get(donId).paymentStatus, 'PENDING_VERIFICATION');
  assert.equal(store.receipts.size, 0, 'Receipt MUST NOT be issued before verified payment');

  // 2. Duplicate order attempt with same idempotencyKey returns existing order idempotently
  const dupOrderRes = createMockRes();
  await createHandler(reqOrder, dupOrderRes);
  assert.equal(dupOrderRes.statusCode, 200);
  assert.equal(dupOrderRes.body.idempotent, true);
  assert.equal(store.donations.size, 1);

  // 3. Verify payment with INVALID signature -> marks FAILED, no receipt issued!
  const verifyHandler = verifyDonationPaymentHandler({
    logger: { info() {}, warn() {}, error() {} },
    verifyIdTokenFn: async () => ({ uid: 'donor_1', name: 'मोहन गुप्ता' }),
    verifyAppCheckFn: async () => ({ appId: 'app-1' }),
    getRazorpayKeySecret: () => keySecret,
    store
  });

  const badVerifyRes = createMockRes();
  await verifyHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer user-token', 'x-firebase-appcheck': 'eyJ.app.check' },
      body: {
        donationId: donId,
        razorpay_order_id: 'order_RzP_1001',
        razorpay_payment_id: 'pay_RzP_9001',
        razorpay_signature: 'tampered_signature_0000'
      }
    },
    badVerifyRes
  );
  assert.equal(badVerifyRes.statusCode, 400);
  assert.equal(badVerifyRes.body.error, 'INVALID_SIGNATURE');
  assert.equal(store.donations.get(donId).paymentStatus, 'FAILED');
  assert.equal(store.receipts.size, 0);

  // 4. Verify payment with REAL HMAC-SHA256 signature -> VERIFIED_SUCCESS + 1:1 Receipt with Anonymous display name
  const validSig = computeRazorpayPaymentSignature('order_RzP_1001', 'pay_RzP_9001', keySecret);
  assert.equal(verifyRazorpayPaymentSignature('order_RzP_1001', 'pay_RzP_9001', validSig, keySecret), true);

  const okVerifyRes = createMockRes();
  await verifyHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer user-token', 'x-firebase-appcheck': 'eyJ.app.check' },
      body: {
        donationId: donId,
        razorpay_order_id: 'order_RzP_1001',
        razorpay_payment_id: 'pay_RzP_9001',
        razorpay_signature: validSig
      }
    },
    okVerifyRes
  );
  assert.equal(okVerifyRes.statusCode, 200);
  assert.equal(okVerifyRes.body.paymentStatus, 'VERIFIED_SUCCESS');
  assert.equal(store.donations.get(donId).paymentStatus, 'VERIFIED_SUCCESS');
  assert.equal(store.receipts.get(donId).donorName, 'गुप्त दाता / Anonymous Donor');

  // 5. Retrying order with same idempotencyKey AFTER success is blocked with 409 DUPLICATE_PAYMENT
  const afterSuccessRes = createMockRes();
  await createHandler(reqOrder, afterSuccessRes);
  assert.equal(afterSuccessRes.statusCode, 409);
  assert.equal(afterSuccessRes.body.error, 'DUPLICATE_PAYMENT');
});

test('razorpayWebhook: verifies webhook HMAC, handles payment.captured idempotently, preserves payment.failed, and updates refund.processed', async () => {
  const store = createInMemoryPaymentStore();
  const webhookSecret = 'whsec_test_secret_123';
  const created = await store.createPendingDonationAndTransaction({
    donationData: {
      donorUid: 'donor_wh_1',
      donorName: 'अनीता देवी',
      amountInr: 501,
      paymentMode: 'RAZORPAY',
      orderId: 'order_wh_501',
      paymentStatus: 'PENDING_VERIFICATION',
      anonymous: false,
      dateStr: '2026-12-01'
    },
    transactionData: { orderId: 'order_wh_501', amountInr: 501, status: 'CREATED' }
  });

  const webhookHandler = createRazorpayWebhookHandler({
    logger: { info() {}, warn() {}, error() {} },
    getWebhookSecret: () => webhookSecret,
    store
  });

  const capturedPayload = JSON.stringify({
    event: 'payment.captured',
    payload: {
      payment: { entity: { id: 'pay_wh_captured_1', order_id: 'order_wh_501', amount: 50100 } }
    }
  });
  const capturedSig = crypto.createHmac('sha256', webhookSecret).update(capturedPayload).digest('hex');

  assert.equal(verifyRazorpayWebhookSignature(capturedPayload, 'wrong_sig', webhookSecret), false);
  assert.equal(verifyRazorpayWebhookSignature(capturedPayload, capturedSig, webhookSecret), true);

  // First webhook capture -> marks VERIFIED_SUCCESS & issues receipt
  const resCap1 = createMockRes();
  await webhookHandler(
    {
      method: 'POST',
      headers: { 'x-razorpay-signature': capturedSig },
      rawBody: Buffer.from(capturedPayload),
      body: JSON.parse(capturedPayload)
    },
    resCap1
  );
  assert.equal(resCap1.statusCode, 200);
  assert.equal(store.donations.get(created.donationId).paymentStatus, 'VERIFIED_SUCCESS');
  assert.equal(store.receipts.size, 1);

  // Duplicate webhook replay -> idempotent, zero duplicate receipt
  const resCap2 = createMockRes();
  await webhookHandler(
    {
      method: 'POST',
      headers: { 'x-razorpay-signature': capturedSig },
      rawBody: Buffer.from(capturedPayload),
      body: JSON.parse(capturedPayload)
    },
    resCap2
  );
  assert.equal(resCap2.statusCode, 200);
  assert.equal(resCap2.body.idempotent, true);

  // Webhook refund -> updates status to REFUNDED + writes audit log
  const refundPayload = JSON.stringify({
    event: 'refund.processed',
    payload: {
      refund: { entity: { id: 'rfnd_777', payment_id: 'pay_wh_captured_1', notes: { reason: 'Donor double debit' } } }
    }
  });
  const refundSig = crypto.createHmac('sha256', webhookSecret).update(refundPayload).digest('hex');
  const resRefund = createMockRes();
  await webhookHandler(
    {
      method: 'POST',
      headers: { 'x-razorpay-signature': refundSig },
      rawBody: Buffer.from(refundPayload),
      body: JSON.parse(refundPayload)
    },
    resRefund
  );
  assert.equal(resRefund.statusCode, 200);
  assert.equal(store.donations.get(created.donationId).paymentStatus, 'REFUNDED');
  assert.equal(store.donations.get(created.donationId).refundRef, 'rfnd_777');
  assert.ok(store.audits.some((a) => a.action === 'REFUND'));
});

test('submitUpiOrManualDonation: NEVER auto-verifies Static UPI QR payments and keeps PENDING_VERIFICATION', async () => {
  const store = createInMemoryPaymentStore();
  const handler = createSubmitUpiOrManualDonationHandler({
    verifyIdTokenFn: async () => ({ uid: 'public_99' }),
    verifyAppCheckFn: async () => ({ appId: 'app-1' }),
    store
  });

  const res = createMockRes();
  await handler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer user-token', 'x-firebase-appcheck': 'eyJ.app.check' },
      body: {
        amountInr: 101,
        donorName: 'विकास पटेल',
        paymentMode: 'UPI',
        paymentProviderRef: 'UTR1234567890',
        paymentStatus: 'VERIFIED_SUCCESS', // client attempts to spoof success
        idempotencyKey: 'upi_idem_key_101'
      }
    },
    res
  );

  assert.equal(res.statusCode, 200);
  assert.equal(res.body.paymentStatus, 'PENDING_VERIFICATION');
  assert.equal(store.donations.get(res.body.donationId).paymentStatus, 'PENDING_VERIFICATION');
  assert.equal(store.receipts.size, 0, 'Static UPI QR must NOT generate verified receipt automatically');
});

test('reconcileOrRefundDonation: strictly Admin-only and logs Audit entries for reconciliation and refund', async () => {
  const store = createInMemoryPaymentStore();
  const seeded = await store.createPendingDonationAndTransaction({
    donationData: {
      donorUid: 'pub_2',
      donorName: 'गीता शर्मा',
      amountInr: 501,
      paymentMode: 'UPI',
      paymentProviderRef: 'UTR-5555',
      paymentStatus: 'PENDING_VERIFICATION'
    },
    transactionData: { amountInr: 501, status: 'PENDING' }
  });

  const handler = createReconcileOrRefundDonationHandler({
    verifyIdTokenFn: async (token) =>
      token === 'admin-tok'
        ? { uid: 'admin_1', email: 'bhagwankibaat4@gmail.com' }
        : { uid: 'pub_2', email: 'public@example.com' },
    lookupAdminRoleFn: async () => false,
    store
  });

  // Public user blocked with 403
  const resForbidden = createMockRes();
  await handler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer pub-tok' },
      body: { donationId: seeded.donationId, action: 'VERIFY' }
    },
    resForbidden
  );
  assert.equal(resForbidden.statusCode, 403);

  // Admin reconciles/verifies -> VERIFIED_SUCCESS + Receipt issued + Audit entry
  const resAdminVerify = createMockRes();
  await handler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer admin-tok' },
      body: { donationId: seeded.donationId, action: 'RECONCILE', externalRef: 'BANK_UTR_5555' }
    },
    resAdminVerify
  );
  assert.equal(resAdminVerify.statusCode, 200);
  assert.equal(store.donations.get(seeded.donationId).paymentStatus, 'VERIFIED_SUCCESS');
  assert.equal(store.receipts.size, 1);

  // Admin refunds -> REFUNDED + Audit entry
  const resRefund = createMockRes();
  await handler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer admin-tok' },
      body: { donationId: seeded.donationId, action: 'REFUND', reason: 'Duplicate UPI transfer', externalRef: 'RFND_MAN_1' }
    },
    resRefund
  );
  assert.equal(resRefund.statusCode, 200);
  assert.equal(store.donations.get(seeded.donationId).paymentStatus, 'REFUNDED');
  assert.ok(store.audits.some((a) => a.action === 'REFUND' && a.entityId === seeded.donationId));
});

test('submitUpiOrManualDonation: rejects missing/placeholder UPI UTR and requires receipt + cashReceiverName for CASH', async () => {
  const store = createInMemoryPaymentStore();
  const handler = createSubmitUpiOrManualDonationHandler({
    verifyIdTokenFn: async () => ({ uid: 'public_77' }),
    verifyAppCheckFn: async () => ({ appId: 'app-1' }),
    store
  });

  // 1. Blank / placeholder UPI UTR rejected with HTTP 400
  for (const badRef of ['', 'MANUAL_PENDING', '123']) {
    const resBadUpi = createMockRes();
    await handler(
      {
        method: 'POST',
        headers: { authorization: 'Bearer user-tok', 'x-firebase-appcheck': 'eyJ.app.check' },
        body: {
          amountInr: 501,
          donorName: 'सुरेश कुमार',
          paymentMode: 'UPI',
          paymentProviderRef: badRef,
          idempotencyKey: `bad_upi_${badRef || 'empty'}`
        }
      },
      resBadUpi
    );
    assert.equal(resBadUpi.statusCode, 400);
    assert.equal(resBadUpi.body.error, 'missing_upi_utr');
  }

  // 2. CASH missing receiver name rejected with HTTP 400
  const resBadCash = createMockRes();
  await handler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer user-tok', 'x-firebase-appcheck': 'eyJ.app.check' },
      body: {
        amountInr: 1100,
        donorName: 'मुकेश यादव',
        paymentMode: 'CASH',
        paymentProviderRef: 'REC-901',
        cashReceiverName: '',
        idempotencyKey: 'bad_cash_1'
      }
    },
    resBadCash
  );
  assert.equal(resBadCash.statusCode, 400);
  assert.equal(resBadCash.body.error, 'missing_cash_details');

  // 3. Valid CASH with manual receipt & cashReceiverName saved as PENDING_VERIFICATION
  const resOkCash = createMockRes();
  await handler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer user-tok', 'x-firebase-appcheck': 'eyJ.app.check' },
      body: {
        amountInr: 1100,
        donorName: 'मुकेश यादव',
        paymentMode: 'CASH',
        manualReceiptNumber: 'REC-901',
        cashReceiverName: 'गौशाला कार्यालय मुनीम',
        idempotencyKey: 'ok_cash_1'
      }
    },
    resOkCash
  );
  assert.equal(resOkCash.statusCode, 200);
  assert.equal(resOkCash.body.paymentStatus, 'PENDING_VERIFICATION');
  assert.equal(store.donations.get(resOkCash.body.donationId).cashReceiverName, 'गौशाला कार्यालय मुनीम');
});

test('verifyDonationPayment: records client paymentFailed as FAILED and protects already VERIFIED_SUCCESS donations', async () => {
  const store = createInMemoryPaymentStore();
  const pending = await store.createPendingDonationAndTransaction({
    donationData: {
      donorUid: 'donor_u1',
      donorName: 'राजेश शर्मा',
      amountInr: 501,
      paymentMode: 'RAZORPAY',
      orderId: 'order_fail_501',
      paymentStatus: 'PENDING_VERIFICATION',
      receiptNumber: 'JBGS-DON-FAIL1'
    },
    transactionData: { amountInr: 501, status: 'PENDING', orderId: 'order_fail_501' }
  });

  const handler = verifyDonationPaymentHandler({
    verifyIdTokenFn: async () => ({ uid: 'donor_u1', name: 'राजेश शर्मा' }),
    verifyAppCheckFn: async () => ({ appId: 'app-1' }),
    getRazorpayKeySecret: () => 'rzp_test_secret',
    store
  });

  const resFail = createMockRes();
  await handler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer tok', 'x-firebase-appcheck': 'eyJ.app.check' },
      body: {
        donationId: pending.donationId,
        orderId: 'order_fail_501',
        paymentFailed: true,
        failureReason: 'BAD_REQUEST_ERROR: Payment cancelled by donor'
      }
    },
    resFail
  );
  assert.equal(resFail.statusCode, 200);
  assert.equal(resFail.body.paymentStatus, 'FAILED');
  assert.equal(store.donations.get(pending.donationId).paymentStatus, 'FAILED');
  assert.ok(store.audits.some((a) => a.action === 'PAYMENT_FAILED' && a.entityId === pending.donationId));

  // Verify an already VERIFIED_SUCCESS donation is NOT downgraded by paymentFailed=true
  await store.markDonationVerifiedAndIssueReceipt({
    donationId: pending.donationId,
    paymentId: 'pay_locked_99',
    orderId: 'order_fail_501',
    paymentMode: 'RAZORPAY',
    actorUid: 'RAZORPAY_WEBHOOK',
    actorName: 'Webhook'
  });
  const resProtect = createMockRes();
  await handler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer tok', 'x-firebase-appcheck': 'eyJ.app.check' },
      body: {
        donationId: pending.donationId,
        orderId: 'order_fail_501',
        paymentFailed: true,
        failureReason: 'Late cancel ping'
      }
    },
    resProtect
  );
  assert.equal(resProtect.statusCode, 200);
  assert.equal(resProtect.body.verified, true);
  assert.equal(store.donations.get(pending.donationId).paymentStatus, 'VERIFIED_SUCCESS');
});

test('Duplicate Transaction ID guard: blocks duplicate UPI UTR across submissions and Admin verification, while permitting FAILED retries', async () => {
  const store = createInMemoryPaymentStore();
  const submitHandler = createSubmitUpiOrManualDonationHandler({
    verifyIdTokenFn: async (tok) => ({ uid: tok === 'u2' ? 'donor_b' : 'donor_a' }),
    verifyAppCheckFn: async () => ({ appId: 'app-1' }),
    store
  });
  const reconcileHandler = createReconcileOrRefundDonationHandler({
    verifyIdTokenFn: async () => ({ uid: 'admin_1', email: 'bhagwankibaat4@gmail.com' }),
    lookupAdminRoleFn: async () => true,
    store
  });

  // 1. Donor A submits UTR4299881100 -> PENDING_VERIFICATION
  const r1 = createMockRes();
  await submitHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer u1', 'x-firebase-appcheck': 'eyJ.app.check' },
      body: {
        amountInr: 501,
        donorName: 'रमेश वर्मा',
        paymentMode: 'UPI',
        paymentProviderRef: 'UTR4299881100',
        idempotencyKey: 'dup_test_key_1'
      }
    },
    r1
  );
  assert.equal(r1.statusCode, 200);
  assert.equal(r1.body.paymentStatus, 'PENDING_VERIFICATION');

  // 2. Donor B attempts to reuse SAME UTR with a new idempotencyKey -> blocked 409 DUPLICATE_TRANSACTION_ID
  const r2 = createMockRes();
  await submitHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer u2', 'x-firebase-appcheck': 'eyJ.app.check' },
      body: {
        amountInr: 501,
        donorName: 'नकली उपयोगकर्ता',
        paymentMode: 'UPI',
        paymentProviderRef: 'UTR4299881100',
        idempotencyKey: 'dup_test_key_2'
      }
    },
    r2
  );
  assert.equal(r2.statusCode, 409);
  assert.equal(r2.body.error, 'DUPLICATE_TRANSACTION_ID');

  // 3. Admin verifies Donor A's donation -> VERIFIED_SUCCESS
  const rVerify = createMockRes();
  await reconcileHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer admin-tok' },
      body: { donationId: r1.body.donationId, action: 'VERIFY' }
    },
    rVerify
  );
  assert.equal(rVerify.statusCode, 200);
  assert.equal(rVerify.body.paymentStatus, 'VERIFIED_SUCCESS');

  // 4. Even if another pending donation somehow carries the same verified UTR, Admin verify blocks duplicate with 409
  const extraPending = await store.createPendingDonationAndTransaction({
    donationData: {
      donorUid: 'donor_c',
      donorName: 'सुरेश',
      amountInr: 501,
      paymentMode: 'UPI',
      paymentProviderRef: 'UTR4299881100',
      paymentStatus: 'PENDING_VERIFICATION'
    },
    transactionData: { amountInr: 501, status: 'PENDING' }
  });
  const rDupVerify = createMockRes();
  await reconcileHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer admin-tok' },
      body: { donationId: extraPending.donationId, action: 'VERIFY' }
    },
    rDupVerify
  );
  assert.equal(rDupVerify.statusCode, 409);
  assert.equal(rDupVerify.body.error, 'DUPLICATE_TRANSACTION_ID');

  // 5. If an earlier pending attempt with UTR9988776655 is marked FAILED, Donor can resubmit cleanly
  const rFailSeed = await store.createPendingDonationAndTransaction({
    donationData: {
      donorUid: 'donor_a',
      donorName: 'रमेश वर्मा',
      amountInr: 101,
      paymentMode: 'UPI',
      paymentProviderRef: 'UTR9988776655',
      paymentStatus: 'FAILED'
    },
    transactionData: { amountInr: 101, status: 'FAILED' }
  });
  assert.ok(rFailSeed.donationId);
  const rRetryOk = createMockRes();
  await submitHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer u1', 'x-firebase-appcheck': 'eyJ.app.check' },
      body: {
        amountInr: 101,
        donorName: 'रमेश वर्मा',
        paymentMode: 'UPI',
        paymentProviderRef: 'UTR9988776655',
        idempotencyKey: 'retry_after_failed_key'
      }
    },
    rRetryOk
  );
  assert.equal(rRetryOk.statusCode, 200);
  assert.equal(rRetryOk.body.paymentStatus, 'PENDING_VERIFICATION');
});

test('Audit regressions: cross-user idempotencyKey conflict, CURRENCY_MISMATCH rejection, malformed webhook JSON, and double-refund guard', async () => {
  const store = createInMemoryPaymentStore();
  const keyId = 'rzp_test_audit';
  const keySecret = 'rzp_test_audit_sec';
  const webhookSecret = 'whsec_audit_test';

  const authByToken = async (tok) => {
    if (tok === 'donor_a_tok') return { uid: 'donor_a', email: 'a@example.com' };
    if (tok === 'donor_b_tok') return { uid: 'donor_b', email: 'b@example.com' };
    if (tok === 'admin_tok') return { uid: 'admin_1', email: 'admin@example.com' };
    throw new Error('unauthorized');
  };

  // Seed pending order owned by donor_a with idempotencyKey
  const seededOrder = await store.createPendingDonationAndTransaction({
    donationData: {
      donorUid: 'donor_a',
      donorName: 'Donor A',
      amountInr: 501,
      paymentMode: 'RAZORPAY',
      orderId: 'order_audit_001',
      receiptNumber: 'JBGS-RCPT-AUD1',
      paymentStatus: 'PENDING_VERIFICATION',
      idempotencyKey: 'shared_key_audit_123'
    },
    transactionData: { amountInr: 501, status: 'PENDING' }
  });

  // 1. Cross-user idempotencyKey reuse in createDonationOrder -> 409 IDEMPOTENCY_KEY_CONFLICT
  const createHandler = createDonationOrderHandler({
    store,
    verifyIdTokenFn: authByToken,
    verifyAppCheckFn: async () => ({ appId: 'app-ok' }),
    getRazorpayCredentials: () => ({ keyId, keySecret }),
    requireValidAppCheck: true
  });
  const rCreateConflict = createMockRes();
  await createHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer donor_b_tok', 'x-firebase-appcheck': 'eyJ.app.check' },
      body: { amountInr: 501, donorName: 'Donor B', idempotencyKey: 'shared_key_audit_123' }
    },
    rCreateConflict
  );
  assert.equal(rCreateConflict.statusCode, 409);
  assert.equal(rCreateConflict.body.error, 'IDEMPOTENCY_KEY_CONFLICT');

  // 2. Cross-user idempotencyKey reuse in submitUpiOrManualDonation -> 409 IDEMPOTENCY_KEY_CONFLICT
  const submitHandler = createSubmitUpiOrManualDonationHandler({
    store,
    verifyIdTokenFn: authByToken,
    verifyAppCheckFn: async () => ({ appId: 'app-ok' }),
    requireValidAppCheck: true
  });
  const rSubmitConflict = createMockRes();
  await submitHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer donor_b_tok', 'x-firebase-appcheck': 'eyJ.app.check' },
      body: {
        amountInr: 501,
        donorName: 'Donor B',
        paymentMode: 'UPI',
        paymentProviderRef: 'UTR1234567890',
        idempotencyKey: 'shared_key_audit_123'
      }
    },
    rSubmitConflict
  );
  assert.equal(rSubmitConflict.statusCode, 409);
  assert.equal(rSubmitConflict.body.error, 'IDEMPOTENCY_KEY_CONFLICT');

  // 3. CURRENCY_MISMATCH from Razorpay API in verifyDonationPayment -> 400 FAILED (never 202 pending)
  const validSig = computeRazorpayPaymentSignature('order_audit_001', 'pay_audit_usd', keySecret);
  const verifyHandler = verifyDonationPaymentHandler({
    store,
    verifyIdTokenFn: authByToken,
    verifyAppCheckFn: async () => ({ appId: 'app-ok' }),
    getRazorpayCredentials: () => ({ keyId, keySecret }),
    requireValidAppCheck: true,
    fetchImpl: async () => ({
      ok: true,
      status: 200,
      text: async () =>
        JSON.stringify({
          id: 'pay_audit_usd',
          order_id: 'order_audit_001',
          amount: 50100,
          currency: 'USD',
          status: 'captured'
        })
    })
  });
  const rCurrMismatch = createMockRes();
  await verifyHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer donor_a_tok', 'x-firebase-appcheck': 'eyJ.app.check' },
      body: {
        donationId: seededOrder.donationId,
        orderId: 'order_audit_001',
        paymentId: 'pay_audit_usd',
        signature: validSig
      }
    },
    rCurrMismatch
  );
  assert.equal(rCurrMismatch.statusCode, 400);
  assert.equal(rCurrMismatch.body.error, 'CURRENCY_MISMATCH');
  assert.equal(rCurrMismatch.body.paymentStatus, 'FAILED');

  // 4. Malformed JSON in razorpayWebhook with valid HMAC -> 400 invalid_webhook_payload (not 500)
  const badRaw = Buffer.from('{not-valid-json', 'utf8');
  const badRawSig = crypto.createHmac('sha256', webhookSecret).update(badRaw).digest('hex');
  const webhookHandler = createRazorpayWebhookHandler({
    store,
    getWebhookSecret: () => webhookSecret
  });
  const rMalformedWebhook = createMockRes();
  await webhookHandler(
    {
      method: 'POST',
      headers: { 'x-razorpay-signature': badRawSig },
      rawBody: badRaw
    },
    rMalformedWebhook
  );
  assert.equal(rMalformedWebhook.statusCode, 400);
  assert.equal(rMalformedWebhook.body.error, 'invalid_webhook_payload');

  // 5. Double refund blocked with 409 ALREADY_REFUNDED without calling Razorpay API again
  const refundedSeed = await store.createPendingDonationAndTransaction({
    donationData: {
      donorUid: 'donor_a',
      donorName: 'Donor A',
      amountInr: 501,
      paymentMode: 'RAZORPAY',
      paymentId: 'pay_already_refunded',
      paymentStatus: 'REFUNDED'
    },
    transactionData: { amountInr: 501, status: 'REFUNDED' }
  });
  let refundApiCalled = false;
  const reconcileHandler = createReconcileOrRefundDonationHandler({
    store,
    verifyIdTokenFn: authByToken,
    lookupAdminRoleFn: async (uid) => uid === 'admin_1',
    getRazorpayCredentials: () => ({ keyId, keySecret }),
    fetchImpl: async () => {
      refundApiCalled = true;
      return { ok: true, json: async () => ({ id: 'rfnd_should_not_run' }) };
    }
  });
  const rDoubleRefund = createMockRes();
  await reconcileHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer admin_tok' },
      body: { donationId: refundedSeed.donationId, action: 'REFUND', reason: 'Retry test' }
    },
    rDoubleRefund
  );
  assert.equal(rDoubleRefund.statusCode, 409);
  assert.equal(rDoubleRefund.body.error, 'ALREADY_REFUNDED');
  assert.equal(refundApiCalled, false);
});

test('Firestore payment store transactions: idempotent receipt issuance, refund lock (409 REFUND_IN_PROGRESS), lock release on API error, and idempotent refund', async () => {
  const collections = new Map();
  let autoId = 1;

  function ensureCol(name) {
    if (!collections.has(name)) collections.set(name, new Map());
    return collections.get(name);
  }

  function makeRef(colName, docId) {
    return {
      colName,
      id: docId,
      async get() {
        const data = ensureCol(colName).get(docId);
        return {
          exists: data !== undefined,
          id: docId,
          ref: this,
          data: () => (data === undefined ? undefined : { ...data })
        };
      },
      async update(patch) {
        const col = ensureCol(colName);
        if (!col.has(docId)) throw new Error(`Missing doc ${colName}/${docId}`);
        col.set(docId, { ...col.get(docId), ...patch });
      }
    };
  }

  const fakeDb = {
    collection(colName) {
      return {
        doc(docId) {
          return makeRef(colName, docId || `auto_${autoId++}`);
        },
        where(field, op, value) {
          return {
            limit() {
              return {
                async get() {
                  const docs = [];
                  for (const [id, data] of ensureCol(colName).entries()) {
                    if (op === '==' && data[field] === value) {
                      docs.push({ id, ref: makeRef(colName, id), data: () => ({ ...data }) });
                    }
                  }
                  return { empty: docs.length === 0, docs };
                }
              };
            }
          };
        }
      };
    },
    async runTransaction(fn) {
      const staged = [];
      const tx = {
        async get(ref) {
          return ref.get();
        },
        update(ref, patch) {
          staged.push({ type: 'update', ref, patch });
        },
        set(ref, data, opts = {}) {
          staged.push({ type: 'set', ref, data, opts });
        }
      };
      const result = await fn(tx);
      for (const op of staged) {
        const col = ensureCol(op.ref.colName);
        if (op.type === 'update') {
          col.set(op.ref.id, { ...(col.get(op.ref.id) || {}), ...op.patch });
        } else if (op.type === 'set') {
          col.set(
            op.ref.id,
            op.opts && op.opts.merge ? { ...(col.get(op.ref.id) || {}), ...op.data } : { ...op.data }
          );
        }
      }
      return result;
    },
    batch() {
      const ops = [];
      return {
        update(ref, patch) {
          ops.push({ type: 'update', ref, patch });
        },
        set(ref, data, opts = {}) {
          ops.push({ type: 'set', ref, data, opts });
        },
        async commit() {
          for (const op of ops) {
            const col = ensureCol(op.ref.colName);
            if (op.type === 'update') {
              col.set(op.ref.id, { ...(col.get(op.ref.id) || {}), ...op.patch });
            } else {
              col.set(
                op.ref.id,
                op.opts && op.opts.merge ? { ...(col.get(op.ref.id) || {}), ...op.data } : { ...op.data }
              );
            }
          }
        }
      };
    }
  };

  // Seed one pending Razorpay donation
  ensureCol('donations').set('don_tx_1', {
    donorUid: 'donor_tx',
    donorName: 'Sita Devi',
    amountInr: 1001,
    paymentMode: 'RAZORPAY',
    orderId: 'order_tx_1',
    paymentId: 'pay_tx_1',
    paymentStatus: 'PENDING_VERIFICATION'
  });

  const store = createFirestorePaymentStore(fakeDb, { serverTimestamp: () => 'SERVER_TS' });

  // 1. Atomic markDonationVerifiedAndIssueReceipt called twice creates only 1 audit log & keeps same receiptNumber
  const v1 = await store.markDonationVerifiedAndIssueReceipt({
    donationId: 'don_tx_1',
    receiptNumber: 'JBGS-TX-001',
    paymentId: 'pay_tx_1',
    orderId: 'order_tx_1',
    paymentMode: 'RAZORPAY',
    actorUid: 'RAZORPAY_WEBHOOK',
    actorName: 'Webhook'
  });
  const v2 = await store.markDonationVerifiedAndIssueReceipt({
    donationId: 'don_tx_1',
    receiptNumber: 'JBGS-TX-002',
    paymentId: 'pay_tx_1',
    orderId: 'order_tx_1',
    paymentMode: 'RAZORPAY',
    actorUid: 'admin_1',
    actorName: 'Admin'
  });
  assert.equal(v1.alreadyVerified, false);
  assert.equal(v2.alreadyVerified, true);
  assert.equal(v2.receiptNumber, 'JBGS-TX-001');
  assert.equal(ensureCol('donationReceipts').get('don_tx_1').receiptNumber, 'JBGS-TX-001');
  assert.equal(ensureCol('donation_receipts').get('don_tx_1').receiptNumber, 'JBGS-TX-001');
  assert.equal(ensureCol('donationAuditLogs').size, 1);

  // 2. Concurrent refund lock blocks second request with 409 REFUND_IN_PROGRESS
  const lock1 = await store.tryAcquireRefundLock({ donationId: 'don_tx_1', actorUid: 'admin_1' });
  assert.equal(lock1.acquired, true);
  const lock2 = await store.tryAcquireRefundLock({ donationId: 'don_tx_1', actorUid: 'admin_2' });
  assert.equal(lock2.acquired, false);
  assert.equal(lock2.reason, 'REFUND_IN_PROGRESS');

  // 3. Releasing lock after Razorpay refund API error allows safe retry via reconcile handler
  await store.releaseRefundLock({ donationId: 'don_tx_1' });
  assert.equal(ensureCol('donations').get('don_tx_1').refundStatus, 'FAILED');

  let apiCalls = 0;
  const reconcileHandler = createReconcileOrRefundDonationHandler({
    store,
    verifyIdTokenFn: async () => ({ uid: 'admin_1', email: 'admin@example.com' }),
    lookupAdminRoleFn: async () => true,
    getRazorpayCredentials: () => ({ keyId: 'rzp_test_k', keySecret: 'rzp_test_s' }),
    fetchImpl: async () => {
      apiCalls++;
      if (apiCalls === 1) {
        return { ok: false, status: 502, text: async () => 'gateway_timeout', json: async () => ({}) };
      }
      return { ok: true, status: 200, text: async () => '{"id":"rfnd_ok_1"}', json: async () => ({ id: 'rfnd_ok_1' }) };
    }
  });

  const resFail = createMockRes();
  await reconcileHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer admin_tok' },
      body: { donationId: 'don_tx_1', action: 'REFUND', reason: 'Duplicate payment' }
    },
    resFail
  );
  assert.equal(resFail.statusCode, 502);
  assert.equal(ensureCol('donations').get('don_tx_1').refundStatus, 'FAILED');
  assert.equal(ensureCol('donations').get('don_tx_1').paymentStatus, 'VERIFIED_SUCCESS');

  const resOk = createMockRes();
  await reconcileHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer admin_tok' },
      body: { donationId: 'don_tx_1', action: 'REFUND', reason: 'Duplicate payment' }
    },
    resOk
  );
  assert.equal(resOk.statusCode, 200);
  assert.equal(ensureCol('donations').get('don_tx_1').paymentStatus, 'REFUNDED');
  assert.equal(ensureCol('donations').get('don_tx_1').refundStatus, 'PROCESSED');

  // 4. Calling markDonationRefunded again is an idempotent no-op
  const auditCountAfterRefund = ensureCol('donationAuditLogs').size;
  const rAgain = await store.markDonationRefunded({
    donationId: 'don_tx_1',
    refundRef: 'rfnd_ok_1',
    actorUid: 'admin_1',
    actorName: 'Admin'
  });
  assert.equal(rAgain.alreadyRefunded, true);
  assert.equal(ensureCol('donationAuditLogs').size, auditCountAfterRefund);
});


