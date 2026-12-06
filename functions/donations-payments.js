/**
 * Jay Bhole Gosala Samiti — Server-Side Online Donation & Payment Verification Functions
 *
 * Security & Integrity Guarantees:
 *  1. Razorpay Key ID, Key Secret, and Webhook Secret are read strictly from Firebase Secret Manager
 *     (`defineSecret`), never hardcoded and never logged or returned to clients (except public `keyId`).
 *  2. Payment success is NEVER trusted from the client alone:
 *     - Online gateway success requires HMAC-SHA256 verification (`razorpay_order_id|razorpay_payment_id`)
 *       or an authenticated Razorpay Webhook (`x-razorpay-signature`) using `crypto.timingSafeEqual`.
 *     - Static UPI QR / Manual donations are ALWAYS stored as `PENDING_VERIFICATION` until
 *       reconciled/verified by an authorized Admin or server-verified webhook.
 *  3. Duplicate payment prevention: enforces `idempotencyKey` and unique `paymentId` checks.
 *  4. Failed payments are preserved with failure reasons and never lost.
 *  5. Receipts (`donation_receipts/{donationId}`) are created ONLY after verified success (`VERIFIED_SUCCESS`).
 *  6. Every verification, failure, refund, or reconciliation writes an immutable `auditLogs` entry.
 */

'use strict';

const crypto = require('crypto');
const {
  PROJECT_ID,
  FIRESTORE_DATABASE_ID,
  DEFAULT_REGION,
  redactSensitiveText,
  verifyAdminCaller,
  verifyAppCheckTokenHeader
} = require('./firebase-diagnostics.js');

const ALLOWED_ORIGINS = Object.freeze([
  'https://gen-lang-client-0821187064.web.app',
  'https://gen-lang-client-0821187064.firebaseapp.com',
  'http://localhost:5000',
  'http://127.0.0.1:5000'
]);

const ALLOWED_PURPOSES = Object.freeze([
  'GAU_SEVA',
  'GREEN_FODDER',
  'MEDICAL_CARE',
  'SHED_MAINTENANCE',
  'SHED_CONSTRUCTION',
  'EMERGENCY_RESCUE',
  'GENERAL'
]);

const DEFAULT_TIMEOUT_MS = 25_000;

function sendJson(res, statusCode, payload) {
  const out = { ...(payload || {}) };
  if (out.error && !out.code) out.code = out.error;
  if (out.code && !out.error) out.error = out.code;
  if (!out.message && (out.messageHi || out.messageEn)) {
    out.message = String(out.messageHi || out.messageEn);
  }
  return res.status(statusCode).json(out);
}

function applyCors(req, res) {
  const origin = req && req.headers ? String(req.headers.origin || '') : '';
  if (origin && ALLOWED_ORIGINS.includes(origin)) {
    res.set('Access-Control-Allow-Origin', origin);
    res.set('Vary', 'Origin');
    res.set('Access-Control-Allow-Methods', 'POST, OPTIONS');
    res.set(
      'Access-Control-Allow-Headers',
      'Content-Type, Authorization, X-Firebase-AppCheck, X-Razorpay-Signature'
    );
  }
}

function sanitizeDonationInput(body) {
  const safe = body && typeof body === 'object' ? body : {};
  const amountInr = Number(safe.amountInr);
  const anonymous = Boolean(safe.anonymous);
  const rawName = typeof safe.donorName === 'string' ? safe.donorName.trim() : '';
  const donorName = rawName
    ? rawName.slice(0, 100)
    : anonymous
      ? 'गुप्त दाता / Anonymous Donor'
      : '';
  const donorPhone = typeof safe.donorPhone === 'string' ? safe.donorPhone.trim().slice(0, 20) : '';
  const donorEmail = typeof safe.donorEmail === 'string' ? safe.donorEmail.trim().slice(0, 120) : '';
  const donorCity = typeof safe.donorCity === 'string' ? safe.donorCity.trim().slice(0, 100) : '';
  const rawPurpose = typeof safe.purpose === 'string' ? safe.purpose.trim().toUpperCase() : 'GAU_SEVA';
  const purpose = ALLOWED_PURPOSES.includes(rawPurpose) ? rawPurpose : 'GAU_SEVA';
  const rawMode = typeof safe.paymentMode === 'string' ? safe.paymentMode.trim().toUpperCase() : 'RAZORPAY';
  const paymentMode = ['UPI', 'RAZORPAY', 'CASH', 'ONLINE'].includes(rawMode) ? rawMode : 'RAZORPAY';
  const paymentProviderRef =
    typeof safe.paymentProviderRef === 'string' ? safe.paymentProviderRef.trim().slice(0, 120) : '';
  const cashReceiverName =
    typeof safe.cashReceiverName === 'string' ? safe.cashReceiverName.trim().slice(0, 100) : '';
  const manualReceiptNumber =
    typeof safe.manualReceiptNumber === 'string' ? safe.manualReceiptNumber.trim().slice(0, 60) : '';
  const idempotencyKey =
    typeof safe.idempotencyKey === 'string' ? safe.idempotencyKey.trim().slice(0, 120) : '';

  const errors = [];
  if (!Number.isFinite(amountInr) || amountInr < 1 || amountInr > 100_000_000) {
    errors.push('दान राशि ₹1 से ₹10,00,00,000 के बीच होनी चाहिए।');
  }
  if (!anonymous && donorName.length < 2) {
    errors.push('कृपया दानदाता का वैध नाम दर्ज करें।');
  }
  if (donorEmail && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(donorEmail)) {
    errors.push('कृपया मान्य ईमेल पता दर्ज करें।');
  }
  if (donorPhone && donorPhone.replace(/\D/g, '').length > 0 && donorPhone.replace(/\D/g, '').length < 6) {
    errors.push('कृपया मान्य मोबाइल नंबर दर्ज करें।');
  }
  if (!idempotencyKey || !/^[A-Za-z0-9_.:-]{8,120}$/.test(idempotencyKey)) {
    errors.push('वैध idempotencyKey आवश्यक है ताकि डुप्लिकेट भुगतान रोका जा सके।');
  }

  return {
    valid: errors.length === 0,
    errors,
    data: {
      amountInr: Math.round(amountInr * 100) / 100,
      amountPaise: Math.round(amountInr * 100),
      anonymous,
      donorName,
      donorPhone,
      donorEmail,
      donorCity,
      purpose,
      paymentMode,
      paymentProviderRef,
      cashReceiverName,
      manualReceiptNumber,
      idempotencyKey
    }
  };
}

function buildReceiptNumber(prefix = 'JBGS-RCPT') {
  const now = new Date();
  const y = String(now.getUTCFullYear());
  const m = String(now.getUTCMonth() + 1).padStart(2, '0');
  const d = String(now.getUTCDate()).padStart(2, '0');
  const suffix = crypto.randomBytes(3).toString('hex').toUpperCase();
  return `${prefix}-${y}${m}${d}-${suffix}`;
}

function todayIsoDate() {
  return new Date().toISOString().slice(0, 10);
}

function computeRazorpayPaymentSignature(orderId, paymentId, keySecret) {
  const cleanOrder = String(orderId || '').trim();
  const cleanPay = String(paymentId || '').trim();
  const cleanSecret = String(keySecret || '').trim();
  if (!cleanOrder || !cleanPay || !cleanSecret) return '';
  return crypto
    .createHmac('sha256', cleanSecret)
    .update(`${cleanOrder}|${cleanPay}`)
    .digest('hex');
}

function verifyRazorpayPaymentSignature(orderId, paymentId, signature, keySecret) {
  const expectedHex = computeRazorpayPaymentSignature(orderId, paymentId, keySecret);
  const providedHex = String(signature || '').trim().toLowerCase();
  if (!expectedHex || !providedHex || expectedHex.length !== providedHex.length) {
    return false;
  }
  try {
    return crypto.timingSafeEqual(
      Buffer.from(expectedHex, 'hex'),
      Buffer.from(providedHex, 'hex')
    );
  } catch {
    return false;
  }
}

function verifyRazorpayWebhookSignature(rawPayload, signatureHeader, webhookSecret) {
  const cleanSecret = String(webhookSecret || '').trim();
  const cleanSig = String(signatureHeader || '').trim().toLowerCase();
  if (!cleanSecret || !cleanSig) return false;
  const payloadStr = Buffer.isBuffer(rawPayload)
    ? rawPayload.toString('utf8')
    : typeof rawPayload === 'string'
      ? rawPayload
      : JSON.stringify(rawPayload || {});
  const expectedHex = crypto
    .createHmac('sha256', cleanSecret)
    .update(payloadStr)
    .digest('hex');
  if (expectedHex.length !== cleanSig.length) return false;
  try {
    return crypto.timingSafeEqual(
      Buffer.from(expectedHex, 'hex'),
      Buffer.from(cleanSig, 'hex')
    );
  } catch {
    return false;
  }
}

async function verifyAuthenticatedCaller(req, verifyIdTokenFn) {
  const authHeader = req && req.headers ? req.headers.authorization || req.headers.Authorization : '';
  const raw = typeof authHeader === 'string' ? authHeader.trim() : '';
  if (!raw.toLowerCase().startsWith('bearer ')) {
    return {
      authenticated: false,
      status: 401,
      errorHi: 'HTTP 401: भुगतान अनुरोध के लिए लॉगिन (Firebase ID Token) आवश्यक है।',
      errorEn: 'Missing Authorization Bearer Firebase ID token.'
    };
  }
  const token = raw.slice(7).trim();
  if (!token || typeof verifyIdTokenFn !== 'function') {
    return {
      authenticated: false,
      status: 401,
      errorHi: 'HTTP 401: अमान्य टोकन या Auth सत्यापन अनुपलब्ध।',
      errorEn: 'Invalid Firebase ID token or verifier unavailable.'
    };
  }
  try {
    const decoded = await verifyIdTokenFn(token, true);
    const uid = String(decoded && decoded.uid ? decoded.uid : '').trim();
    if (!uid) {
      return {
        authenticated: false,
        status: 401,
        errorHi: 'HTTP 401: उपयोगकर्ता UID प्राप्त नहीं हुई।',
        errorEn: 'Decoded token missing uid.'
      };
    }
    return {
      authenticated: true,
      uid,
      email: String(decoded && decoded.email ? decoded.email : '').trim(),
      name: String(decoded && decoded.name ? decoded.name : '').trim()
    };
  } catch (err) {
    return {
      authenticated: false,
      status: 401,
      errorHi: 'HTTP 401: सत्र समाप्त हो गया है। कृपया पुनः लॉगिन करें।',
      errorEn: redactSensitiveText(err && err.message ? err.message : 'Token verification failed')
    };
  }
}

/**
 * Abstract Firestore Store interface (backed by real `firestoreDb` in production
 * or an in-memory store in Node unit tests).
 */
function createFirestorePaymentStore(firestoreDb, FieldValue) {
  const serverNow = () => (FieldValue && typeof FieldValue.serverTimestamp === 'function' ? FieldValue.serverTimestamp() : new Date().toISOString());

  return {
    serverNow,
    async findDonationByIdempotencyKey(idempotencyKey) {
      const snap = await firestoreDb
        .collection('donations')
        .where('idempotencyKey', '==', idempotencyKey)
        .limit(1)
        .get();
      if (snap.empty) return null;
      const doc = snap.docs[0];
      return { id: doc.id, ...doc.data() };
    },
    async findDonationByOrderId(orderId) {
      const snap = await firestoreDb
        .collection('donations')
        .where('orderId', '==', orderId)
        .limit(1)
        .get();
      if (snap.empty) return null;
      const doc = snap.docs[0];
      return { id: doc.id, ...doc.data() };
    },
    async findDonationByPaymentId(paymentId) {
      const snap = await firestoreDb
        .collection('donations')
        .where('paymentId', '==', paymentId)
        .limit(1)
        .get();
      if (snap.empty) return null;
      const doc = snap.docs[0];
      return { id: doc.id, ...doc.data() };
    },
    async getDonationById(donationId) {
      const snap = await firestoreDb.collection('donations').doc(donationId).get();
      if (!snap.exists) return null;
      return { id: snap.id, ...snap.data() };
    },
    async createPendingDonationAndTransaction({ donationData, transactionData }) {
      const donRef = firestoreDb.collection('donations').doc();
      const txRef = firestoreDb.collection('payment_transactions').doc();
      const now = serverNow();
      const batch = firestoreDb.batch();
      batch.set(donRef, { ...donationData, createdAt: now, updatedAt: now });
      batch.set(txRef, {
        ...transactionData,
        entityType: 'DONATION',
        entityId: donRef.id,
        createdAt: now,
        updatedAt: now
      });
      await batch.commit();
      return { donationId: donRef.id, transactionId: txRef.id };
    },
    async markDonationVerifiedAndIssueReceipt({
      donationId,
      receiptNumber,
      paymentId,
      orderId,
      paymentMode,
      actorUid,
      actorName,
      reconciliationStatus = 'MATCHED',
      auditSummary = ''
    }) {
      const donRef = firestoreDb.collection('donations').doc(donationId);
      const donSnap = await donRef.get();
      if (!donSnap.exists) return null;
      const existing = donSnap.data() || {};
      const finalReceiptNo = existing.receiptNumber || receiptNumber || buildReceiptNumber();
      const now = serverNow();

      const batch = firestoreDb.batch();
      batch.update(donRef, {
        paymentStatus: 'VERIFIED_SUCCESS',
        transactionStatus: 'SUCCESS',
        reconciliationStatus,
        paymentId: paymentId || existing.paymentId || '',
        orderId: orderId || existing.orderId || '',
        paymentProviderRef: paymentId || existing.paymentProviderRef || orderId || finalReceiptNo,
        receiptNumber: finalReceiptNo,
        updatedAt: now
      });

      const receiptRef = firestoreDb.collection('donation_receipts').doc(donationId);
      batch.set(
        receiptRef,
        {
          receiptNumber: finalReceiptNo,
          donationId,
          donorUid: existing.donorUid || '',
          donorName: existing.anonymous ? 'गुप्त दाता / Anonymous Donor' : existing.donorName || '',
          actualDonorName: existing.donorName || '',
          anonymous: Boolean(existing.anonymous),
          amountInr: Number(existing.amountInr || 0),
          purpose: existing.purpose || 'GAU_SEVA',
          paymentMode: paymentMode || existing.paymentMode || 'RAZORPAY',
          paymentId: paymentId || existing.paymentId || '',
          orderId: orderId || existing.orderId || '',
          dateStr: existing.dateStr || todayIsoDate(),
          issuedAt: now,
          verifiedBy: actorUid || 'SYSTEM_WEBHOOK'
        },
        { merge: true }
      );

      const txSnap = await firestoreDb
        .collection('payment_transactions')
        .where('entityId', '==', donationId)
        .limit(5)
        .get();
      for (const txDoc of txSnap.docs) {
        batch.update(txDoc.ref, {
          status: 'SUCCESS',
          paymentId: paymentId || existing.paymentId || '',
          orderId: orderId || existing.orderId || '',
          verifiedAt: now,
          updatedAt: now
        });
      }

      const auditRef = firestoreDb.collection('auditLogs').doc();
      batch.set(auditRef, {
        actorUid: actorUid || 'SYSTEM',
        actorName: actorName || 'Payment Verifier',
        actorRole: actorUid === 'RAZORPAY_WEBHOOK' ? 'SYSTEM' : 'ADMIN',
        action: 'VERIFY_PAYMENT',
        module: 'donations',
        entityId: donationId,
        summary: (auditSummary || `Verified donation ${donationId} (${finalReceiptNo})`).slice(0, 300),
        createdAt: now
      });

      await batch.commit();
      return { donationId, receiptNumber: finalReceiptNo };
    },
    async markDonationFailed({
      donationId,
      paymentId = '',
      orderId = '',
      failureReason = 'Payment failed',
      actorUid = 'SYSTEM',
      actorName = 'Payment Gateway',
      actorRole = ''
    }) {
      const donRef = firestoreDb.collection('donations').doc(donationId);
      const donSnap = await donRef.get();
      if (!donSnap.exists) return null;
      const existing = donSnap.data() || {};
      const now = serverNow();
      const resolvedActorRole = actorRole || (actorUid === 'RAZORPAY_WEBHOOK' ? 'SYSTEM' : 'ADMIN');

      const batch = firestoreDb.batch();
      batch.update(donRef, {
        paymentStatus: 'FAILED',
        transactionStatus: 'FAILED',
        reconciliationStatus: 'FAILED',
        paymentId: paymentId || existing.paymentId || '',
        orderId: orderId || existing.orderId || '',
        failureReason: String(failureReason || 'Payment failed').slice(0, 300),
        updatedAt: now
      });

      const txSnap = await firestoreDb
        .collection('payment_transactions')
        .where('entityId', '==', donationId)
        .limit(5)
        .get();
      for (const txDoc of txSnap.docs) {
        batch.update(txDoc.ref, {
          status: 'FAILED',
          failureReason: String(failureReason || 'Payment failed').slice(0, 300),
          updatedAt: now
        });
      }

      const auditRef = firestoreDb.collection('auditLogs').doc();
      batch.set(auditRef, {
        actorUid,
        actorName,
        actorRole: resolvedActorRole,
        action: 'PAYMENT_FAILED',
        module: 'donations',
        entityId: donationId,
        summary: `Donation ${donationId} marked FAILED: ${String(failureReason).slice(0, 180)}`,
        createdAt: now
      });

      await batch.commit();
      return { donationId, status: 'FAILED' };
    },
    async markDonationRefunded({
      donationId,
      refundRef = '',
      refundReason = '',
      actorUid = 'SYSTEM',
      actorName = 'Admin'
    }) {
      const donRef = firestoreDb.collection('donations').doc(donationId);
      const donSnap = await donRef.get();
      if (!donSnap.exists) return null;
      const now = serverNow();

      const batch = firestoreDb.batch();
      batch.update(donRef, {
        paymentStatus: 'REFUNDED',
        transactionStatus: 'REFUNDED',
        refundStatus: 'PROCESSED',
        reconciliationStatus: 'REFUNDED',
        refundRef: String(refundRef || '').slice(0, 120),
        refundReason: String(refundReason || 'Admin initiated refund').slice(0, 300),
        updatedAt: now
      });

      const txSnap = await firestoreDb
        .collection('payment_transactions')
        .where('entityId', '==', donationId)
        .limit(5)
        .get();
      for (const txDoc of txSnap.docs) {
        batch.update(txDoc.ref, {
          status: 'REFUNDED',
          refundRef: String(refundRef || '').slice(0, 120),
          updatedAt: now
        });
      }

      const auditRef = firestoreDb.collection('auditLogs').doc();
      batch.set(auditRef, {
        actorUid,
        actorName,
        actorRole: actorUid === 'RAZORPAY_WEBHOOK' ? 'SYSTEM' : 'ADMIN',
        action: 'REFUND',
        module: 'donations',
        entityId: donationId,
        summary: `Refunded donation ${donationId} (Ref: ${refundRef || 'MANUAL'}) — ${String(refundReason).slice(0, 140)}`,
        createdAt: now
      });

      await batch.commit();
      return { donationId, status: 'REFUNDED' };
    }
  };
}

/**
 * 1. `createDonationOrder` — Creates a server-verified Razorpay Order + Pending Donation record.
 */
function createDonationOrderHandler(deps = {}) {
  const logger = deps.logger || console;
  const fetchImpl = deps.fetchImpl || globalThis.fetch;
  const verifyIdTokenFn = deps.verifyIdTokenFn || null;
  const verifyAppCheckFn = deps.verifyAppCheckFn || null;
  const requireValidAppCheck = deps.requireValidAppCheck !== false;
  const getRazorpayCredentials =
    deps.getRazorpayCredentials ||
    (() => ({
      keyId: process.env.RAZORPAY_KEY_ID || '',
      keySecret: process.env.RAZORPAY_KEY_SECRET || ''
    }));
  const store = deps.store;

  return async function handleCreateDonationOrder(req, res) {
    applyCors(req, res);
    if (req.method === 'OPTIONS') return res.status(204).send('');
    if (req.method !== 'POST') {
      return sendJson(res, 405, { ok: false, error: 'method_not_allowed' });
    }

    const authCheck = await verifyAuthenticatedCaller(req, verifyIdTokenFn);
    if (!authCheck.authenticated) {
      return sendJson(res, 401, {
        ok: false,
        error: 'unauthenticated',
        messageHi: authCheck.errorHi,
        messageEn: authCheck.errorEn
      });
    }

    if (requireValidAppCheck) {
      const appCheckInfo = await verifyAppCheckTokenHeader(req, verifyAppCheckFn);
      if (!appCheckInfo.valid) {
        return sendJson(res, 401, {
          ok: false,
          error: 'app_check_invalid',
          messageHi: 'HTTP 401: सुरक्षा टोकन (App Check) मान्य नहीं है।'
        });
      }
    }

    const parsed = sanitizeDonationInput(req.body);
    if (!parsed.valid) {
      return sendJson(res, 400, {
        ok: false,
        error: 'invalid_donation_input',
        messageHi: parsed.errors[0],
        errors: parsed.errors
      });
    }
    const d = parsed.data;

    // Duplicate payment / idempotency guard
    const existing = await store.findDonationByIdempotencyKey(d.idempotencyKey);
    if (existing) {
      if (existing.paymentStatus === 'VERIFIED_SUCCESS') {
        return sendJson(res, 409, {
          ok: false,
          error: 'DUPLICATE_PAYMENT',
          donationId: existing.id,
          receiptNumber: existing.receiptNumber,
          messageHi: 'यह दान भुगतान पहले ही सत्यापित हो चुका है। डुप्लिकेट भुगतान रोक दिया गया।'
        });
      }
      if (existing.orderId && existing.paymentStatus === 'PENDING_VERIFICATION') {
        const creds = getRazorpayCredentials();
        const existingKeyId = String(creds.keyId || '').trim();
        return sendJson(res, 200, {
          ok: true,
          idempotent: true,
          donationId: existing.id,
          orderId: existing.orderId,
          receiptNumber: existing.receiptNumber,
          amountPaise: d.amountPaise,
          currency: 'INR',
          keyId: existingKeyId,
          razorpayKeyId: existingKeyId,
          messageHi: 'सुरक्षित भुगतान ऑर्डर तैयार है।'
        });
      }
    }

    const { keyId, keySecret } = getRazorpayCredentials();
    const cleanKeyId = String(keyId || '').trim();
    const cleanKeySecret = String(keySecret || '').trim();
    if (!cleanKeyId || !cleanKeySecret) {
      return sendJson(res, 412, {
        ok: false,
        error: 'MERCHANT_NOT_CONFIGURED',
        messageHi:
          'ऑनलाइन पेमेंट गेटवे (Razorpay) अभी सर्वर पर सक्रिय नहीं है। कृपया Firebase Secret Manager में RAZORPAY_KEY_ID, RAZORPAY_KEY_SECRET और RAZORPAY_WEBHOOK_SECRET सेट करें, या नीचे UPI QR के माध्यम से दान करें।',
        messageEn:
          'Razorpay merchant secrets are not configured on server. Use UPI QR or configure RAZORPAY_KEY_ID & RAZORPAY_KEY_SECRET.'
      });
    }

    const receiptNumber = buildReceiptNumber('JBGS-RCPT');
    const authHeader = 'Basic ' + Buffer.from(`${cleanKeyId}:${cleanKeySecret}`).toString('base64');

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), DEFAULT_TIMEOUT_MS);
    try {
      const rzResp = await fetchImpl('https://api.razorpay.com/v1/orders', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: authHeader
        },
        body: JSON.stringify({
          amount: d.amountPaise,
          currency: 'INR',
          receipt: receiptNumber,
          notes: {
            purpose: d.purpose,
            anonymous: String(d.anonymous),
            donorUid: authCheck.uid,
            idempotencyKey: d.idempotencyKey
          }
        }),
        signal: controller.signal
      });

      const rawText = await rzResp.text();
      if (!rzResp.ok) {
        logger.error('[createDonationOrder] Razorpay order creation failed', {
          status: rzResp.status,
          body: redactSensitiveText(rawText, [cleanKeyId, cleanKeySecret]).slice(0, 400)
        });
        return sendJson(res, 502, {
          ok: false,
          error: 'RAZORPAY_ORDER_FAILED',
          messageHi: `भुगतान ऑर्डर नहीं बन सका (HTTP ${rzResp.status})। कृपया पुनः प्रयास करें।`
        });
      }

      const rzOrder = JSON.parse(rawText);
      const orderId = String(rzOrder.id || '').trim();
      if (!orderId) {
        return sendJson(res, 502, {
          ok: false,
          error: 'INVALID_RAZORPAY_ORDER',
          messageHi: 'भुगतान गेटवे से मान्य Order ID प्राप्त नहीं हुई।'
        });
      }

      const created = await store.createPendingDonationAndTransaction({
        donationData: {
          donorUid: authCheck.uid,
          donorName: d.donorName,
          donorPhone: d.donorPhone,
          donorEmail: d.donorEmail,
          donorCity: d.donorCity,
          anonymous: d.anonymous,
          purpose: d.purpose,
          amountInr: d.amountInr,
          paymentMode: 'RAZORPAY',
          paymentProviderRef: orderId,
          orderId,
          paymentId: '',
          idempotencyKey: d.idempotencyKey,
          paymentStatus: 'PENDING_VERIFICATION',
          transactionStatus: 'CREATED',
          reconciliationStatus: 'PENDING',
          refundStatus: 'NONE',
          receiptNumber,
          dateStr: todayIsoDate(),
          recordedBy: authCheck.uid,
          archived: false
        },
        transactionData: {
          payerUid: authCheck.uid,
          amountInr: d.amountInr,
          amountPaise: d.amountPaise,
          currency: 'INR',
          paymentMode: 'RAZORPAY',
          orderId,
          paymentId: '',
          idempotencyKey: d.idempotencyKey,
          status: 'CREATED'
        }
      });

      return sendJson(res, 200, {
        ok: true,
        donationId: created.donationId,
        transactionId: created.transactionId,
        orderId,
        receiptNumber,
        amountPaise: d.amountPaise,
        currency: 'INR',
        keyId: cleanKeyId,
        razorpayKeyId: cleanKeyId,
        messageHi: 'सुरक्षित भुगतान ऑर्डर तैयार है।'
      });
    } catch (err) {
      logger.error('[createDonationOrder] Unexpected error', {
        message: redactSensitiveText(err && err.message ? err.message : String(err), [cleanKeySecret])
      });
      return sendJson(res, 502, {
        ok: false,
        error: 'GATEWAY_NETWORK_ERROR',
        messageHi: 'भुगतान गेटवे सर्वर से संपर्क नहीं हो सका। कृपया पुनः प्रयास करें।'
      });
    } finally {
      clearTimeout(timer);
    }
  };
}

/**
 * 2. `verifyDonationPayment` — Verifies Razorpay checkout HMAC signature before issuing Receipt.
 */
function verifyDonationPaymentHandler(deps = {}) {
  const logger = deps.logger || console;
  const verifyIdTokenFn = deps.verifyIdTokenFn || null;
  const verifyAppCheckFn = deps.verifyAppCheckFn || null;
  const requireValidAppCheck = deps.requireValidAppCheck !== false;
  const getRazorpayKeySecret =
    deps.getRazorpayKeySecret || (() => process.env.RAZORPAY_KEY_SECRET || '');
  const store = deps.store;

  return async function handleVerifyDonationPayment(req, res) {
    applyCors(req, res);
    if (req.method === 'OPTIONS') return res.status(204).send('');
    if (req.method !== 'POST') return sendJson(res, 405, { ok: false, error: 'method_not_allowed' });

    const authCheck = await verifyAuthenticatedCaller(req, verifyIdTokenFn);
    if (!authCheck.authenticated) {
      return sendJson(res, 401, {
        ok: false,
        error: 'unauthenticated',
        messageHi: authCheck.errorHi,
        messageEn: authCheck.errorEn
      });
    }

    if (requireValidAppCheck) {
      const appCheckInfo = await verifyAppCheckTokenHeader(req, verifyAppCheckFn);
      if (!appCheckInfo.valid) {
        return sendJson(res, 401, {
          ok: false,
          error: 'app_check_invalid',
          messageHi: 'HTTP 401: सुरक्षा टोकन (App Check) मान्य नहीं है।'
        });
      }
    }

    const body = req.body && typeof req.body === 'object' ? req.body : {};
    const donationId = String(body.donationId || '').trim();
    const orderId = String(body.razorpay_order_id || body.orderId || '').trim();
    const paymentId = String(body.razorpay_payment_id || body.paymentId || '').trim();
    const signature = String(body.razorpay_signature || body.signature || '').trim();
    const paymentFailedFlag = body.paymentFailed === true;
    const failureReason = String(body.failureReason || 'Cancelled or failed during Razorpay Checkout')
      .trim()
      .slice(0, 240);

    if (!donationId || (!paymentFailedFlag && (!orderId || !paymentId || !signature))) {
      return sendJson(res, 400, {
        ok: false,
        error: 'missing_verification_fields',
        messageHi: 'भुगतान सत्यापन के लिए donationId, orderId, paymentId और signature आवश्यक हैं।'
      });
    }

    const existingDonation = await store.getDonationById(donationId);
    if (!existingDonation) {
      return sendJson(res, 404, { ok: false, error: 'donation_not_found', messageHi: 'दान रिकॉर्ड नहीं मिला।' });
    }
    if (existingDonation.donorUid && existingDonation.donorUid !== authCheck.uid) {
      return sendJson(res, 403, {
        ok: false,
        error: 'forbidden_donor_mismatch',
        messageHi: 'यह दान रिकॉर्ड आपके खाते से संबंधित नहीं है।'
      });
    }
    if (existingDonation.orderId && orderId && existingDonation.orderId !== orderId) {
      return sendJson(res, 400, {
        ok: false,
        error: 'order_id_mismatch',
        messageHi: 'Order ID का मिलान नहीं हुआ।'
      });
    }

    // Already verified idempotently? Never overwrite verified payment with a client failure report!
    if (existingDonation.paymentStatus === 'VERIFIED_SUCCESS' && (paymentFailedFlag || existingDonation.paymentId === paymentId)) {
      return sendJson(res, 200, {
        ok: true,
        verified: true,
        idempotent: true,
        paymentStatus: 'VERIFIED_SUCCESS',
        donationId,
        receiptId: donationId,
        receiptNumber: existingDonation.receiptNumber,
        messageHi: 'भुगतान पहले से सत्यापित है। डिजिटल रसीद तैयार है।'
      });
    }

    if (paymentFailedFlag) {
      await store.markDonationFailed({
        donationId,
        orderId: orderId || existingDonation.orderId || '',
        paymentId,
        failureReason,
        actorUid: authCheck.uid,
        actorName: authCheck.name || 'Donor Checkout',
        actorRole: 'PUBLIC'
      });
      return sendJson(res, 200, {
        ok: false,
        verified: false,
        error: 'PAYMENT_FAILED',
        paymentStatus: 'FAILED',
        donationId,
        receiptNumber: existingDonation.receiptNumber || '',
        messageHi: 'ऑनलाइन भुगतान पूर्ण नहीं हुआ (असफल / रद्द दर्ज)। आप पुनः प्रयास कर सकते हैं।',
        messageEn: 'Online payment did not complete and was recorded as FAILED. You can retry.'
      });
    }

    // Prevent one Razorpay paymentId from verifying multiple donations
    const dupPayment = await store.findDonationByPaymentId(paymentId);
    if (dupPayment && dupPayment.id !== donationId) {
      return sendJson(res, 409, {
        ok: false,
        error: 'DUPLICATE_PAYMENT_ID',
        messageHi: 'यह Payment ID पहले ही किसी अन्य दान के लिए उपयोग हो चुकी है।'
      });
    }

    const keySecret = String(getRazorpayKeySecret() || '').trim();
    if (!keySecret) {
      return sendJson(res, 412, {
        ok: false,
        error: 'MERCHANT_NOT_CONFIGURED',
        messageHi: 'Razorpay Key Secret सर्वर पर सेट नहीं है।'
      });
    }

    const validSig = verifyRazorpayPaymentSignature(orderId, paymentId, signature, keySecret);
    if (!validSig) {
      await store.markDonationFailed({
        donationId,
        orderId,
        paymentId,
        failureReason: 'Invalid Razorpay HMAC signature',
        actorUid: authCheck.uid,
        actorName: authCheck.name || 'Donor Checkout'
      });
      logger.warn('[verifyDonationPayment] Signature verification failed', { donationId, orderId });
      return sendJson(res, 400, {
        ok: false,
        verified: false,
        error: 'INVALID_SIGNATURE',
        paymentStatus: 'FAILED',
        messageHi: 'भुगतान हस्ताक्षर सत्यापन विफल रहा। रसीद जारी नहीं की गई।'
      });
    }

    const result = await store.markDonationVerifiedAndIssueReceipt({
      donationId,
      paymentId,
      orderId,
      paymentMode: 'RAZORPAY',
      actorUid: authCheck.uid,
      actorName: authCheck.name || 'Razorpay Checkout',
      auditSummary: `Razorpay signature verified payment ${paymentId}`
    });

    return sendJson(res, 200, {
      ok: true,
      verified: true,
      paymentStatus: 'VERIFIED_SUCCESS',
      donationId,
      receiptId: donationId,
      paymentId,
      orderId,
      receiptNumber: result.receiptNumber,
      messageHi: 'भुगतान सत्यापित हो गया। डिजिटल रसीद तैयार है।'
    });
  };
}

/**
 * 3. `razorpayWebhook` — Authoritative server-to-server webhook verification.
 */
function createRazorpayWebhookHandler(deps = {}) {
  const logger = deps.logger || console;
  const getWebhookSecret =
    deps.getWebhookSecret || (() => process.env.RAZORPAY_WEBHOOK_SECRET || '');
  const store = deps.store;

  return async function handleRazorpayWebhook(req, res) {
    if (req.method !== 'POST') {
      return res.status(405).json({ ok: false, error: 'method_not_allowed' });
    }

    const webhookSecret = String(getWebhookSecret() || '').trim();
    if (!webhookSecret) {
      return res.status(503).json({ ok: false, error: 'webhook_secret_not_configured' });
    }

    const sig = req.headers ? req.headers['x-razorpay-signature'] || req.headers['X-Razorpay-Signature'] : '';
    const rawBody = req.rawBody !== undefined ? req.rawBody : req.body;
    if (!verifyRazorpayWebhookSignature(rawBody, sig, webhookSecret)) {
      logger.warn('[razorpayWebhook] Invalid webhook signature');
      return res.status(400).json({ ok: false, error: 'invalid_webhook_signature' });
    }

    const event =
      req.body && typeof req.body === 'object'
        ? req.body
        : JSON.parse(Buffer.isBuffer(rawBody) ? rawBody.toString('utf8') : String(rawBody || '{}'));

    const eventType = String(event.event || '').trim();
    const paymentEntity = event?.payload?.payment?.entity || {};
    const refundEntity = event?.payload?.refund?.entity || {};
    const orderId = String(paymentEntity.order_id || '').trim();
    const paymentId = String(paymentEntity.id || refundEntity.payment_id || '').trim();

    let donation = null;
    if (orderId) donation = await store.findDonationByOrderId(orderId);
    if (!donation && paymentId) donation = await store.findDonationByPaymentId(paymentId);
    if (!donation) {
      return res.status(200).json({ ok: true, ignored: true, reason: 'no_matching_donation' });
    }

    if (eventType === 'payment.captured' || eventType === 'order.paid') {
      if (donation.paymentStatus === 'VERIFIED_SUCCESS') {
        return res.status(200).json({ ok: true, idempotent: true, donationId: donation.id });
      }
      const resVerify = await store.markDonationVerifiedAndIssueReceipt({
        donationId: donation.id,
        paymentId: paymentId || donation.paymentId,
        orderId: orderId || donation.orderId,
        paymentMode: 'RAZORPAY',
        actorUid: 'RAZORPAY_WEBHOOK',
        actorName: 'Razorpay Webhook',
        auditSummary: `Webhook ${eventType} confirmed ${paymentId || orderId}`
      });
      return res.status(200).json({
        ok: true,
        event: eventType,
        donationId: donation.id,
        receiptNumber: resVerify.receiptNumber
      });
    }

    if (eventType === 'payment.failed') {
      if (donation.paymentStatus === 'VERIFIED_SUCCESS') {
        // Never overwrite an already captured successful donation
        return res.status(200).json({ ok: true, idempotent: true, preservedSuccess: true });
      }
      const reason =
        paymentEntity.error_description ||
        paymentEntity.error_reason ||
        'Gateway reported payment.failed';
      await store.markDonationFailed({
        donationId: donation.id,
        paymentId,
        orderId,
        failureReason: reason,
        actorUid: 'RAZORPAY_WEBHOOK',
        actorName: 'Razorpay Webhook'
      });
      return res.status(200).json({ ok: true, event: eventType, donationId: donation.id, status: 'FAILED' });
    }

    if (eventType === 'refund.processed' || eventType === 'refund.created') {
      await store.markDonationRefunded({
        donationId: donation.id,
        refundRef: String(refundEntity.id || paymentId || ''),
        refundReason: String(refundEntity.notes?.reason || 'Razorpay webhook refund processed'),
        actorUid: 'RAZORPAY_WEBHOOK',
        actorName: 'Razorpay Webhook'
      });
      return res.status(200).json({ ok: true, event: eventType, donationId: donation.id, status: 'REFUNDED' });
    }

    return res.status(200).json({ ok: true, ignored: true, event: eventType });
  };
}

/**
 * 4. `submitUpiOrManualDonation` — Safely records UPI / QR / Cash donation ALWAYS as PENDING_VERIFICATION.
 */
function createSubmitUpiOrManualDonationHandler(deps = {}) {
  const verifyIdTokenFn = deps.verifyIdTokenFn || null;
  const verifyAppCheckFn = deps.verifyAppCheckFn || null;
  const requireValidAppCheck = deps.requireValidAppCheck !== false;
  const store = deps.store;

  return async function handleSubmitUpiOrManualDonation(req, res) {
    applyCors(req, res);
    if (req.method === 'OPTIONS') return res.status(204).send('');
    if (req.method !== 'POST') return sendJson(res, 405, { ok: false, error: 'method_not_allowed' });

    const authCheck = await verifyAuthenticatedCaller(req, verifyIdTokenFn);
    if (!authCheck.authenticated) {
      return sendJson(res, 401, {
        ok: false,
        error: 'unauthenticated',
        messageHi: authCheck.errorHi,
        messageEn: authCheck.errorEn
      });
    }
    if (requireValidAppCheck) {
      const appCheckInfo = await verifyAppCheckTokenHeader(req, verifyAppCheckFn);
      if (!appCheckInfo.valid) {
        return sendJson(res, 401, {
          ok: false,
          error: 'app_check_invalid',
          messageHi: 'HTTP 401: सुरक्षा टोकन (App Check) मान्य नहीं है।',
          messageEn: 'Invalid or missing Firebase App Check token.'
        });
      }
    }

    const parsed = sanitizeDonationInput(req.body);
    if (!parsed.valid) {
      return sendJson(res, 400, {
        ok: false,
        error: 'invalid_donation_input',
        messageHi: parsed.errors[0],
        errors: parsed.errors
      });
    }
    const d = parsed.data;

    const existing = await store.findDonationByIdempotencyKey(d.idempotencyKey);
    if (existing) {
      return sendJson(res, 200, {
        ok: true,
        idempotent: true,
        donationId: existing.id,
        receiptId: existing.id,
        receiptNumber: existing.receiptNumber,
        paymentStatus: existing.paymentStatus,
        messageHi: 'दान प्रविष्टि पहले ही दर्ज हो चुकी है।'
      });
    }

    const receiptNumber = buildReceiptNumber('JBGS-RCPT');
    const safeMode = d.paymentMode === 'CASH' ? 'CASH' : 'UPI';
    const rawRef = d.paymentProviderRef || d.manualReceiptNumber || '';
    const invalidPlaceholders = new Set(['MANUAL_PENDING', 'UPI_PENDING_UTR', 'CASH_PENDING', 'PENDING']);

    if (safeMode === 'UPI') {
      if (!rawRef || invalidPlaceholders.has(rawRef.toUpperCase()) || !/^[A-Za-z0-9._-]{6,60}$/.test(rawRef)) {
        return sendJson(res, 400, {
          ok: false,
          error: 'missing_upi_utr',
          messageHi: 'UPI भुगतान के बाद 6+ अक्षरों/अंकों की मान्य UTR / ट्रांजेक्शन संदर्भ संख्या दर्ज करें।',
          messageEn: 'Please enter a valid 6+ character UPI UTR / Transaction Reference.'
        });
      }
    } else if (safeMode === 'CASH') {
      if (!rawRef || rawRef.length < 2 || !d.cashReceiverName || d.cashReceiverName.length < 2) {
        return sendJson(res, 400, {
          ok: false,
          error: 'missing_cash_details',
          messageHi: 'नकद दान के लिए मैन्युअल रसीद संख्या और प्राप्तकर्ता का नाम आवश्यक है।',
          messageEn: 'Manual receipt number and cash receiver name are required for Cash donations.'
        });
      }
    }

    const ref = rawRef;

    // CRITICAL: Static UPI QR & Manual submissions NEVER auto-verify!
    const created = await store.createPendingDonationAndTransaction({
      donationData: {
        donorUid: authCheck.uid,
        donorName: d.donorName,
        donorPhone: d.donorPhone,
        donorEmail: d.donorEmail,
        donorCity: d.donorCity,
        anonymous: d.anonymous,
        purpose: d.purpose,
        amountInr: d.amountInr,
        paymentMode: safeMode,
        paymentProviderRef: ref,
        cashReceiverName: safeMode === 'CASH' ? d.cashReceiverName : '',
        orderId: '',
        paymentId: '',
        idempotencyKey: d.idempotencyKey,
        paymentStatus: 'PENDING_VERIFICATION',
        transactionStatus: 'PENDING',
        reconciliationStatus: 'PENDING',
        refundStatus: 'NONE',
        receiptNumber,
        dateStr: todayIsoDate(),
        recordedBy: authCheck.uid,
        archived: false
      },
      transactionData: {
        payerUid: authCheck.uid,
        amountInr: d.amountInr,
        amountPaise: d.amountPaise,
        currency: 'INR',
        paymentMode: safeMode,
        paymentProviderRef: ref,
        idempotencyKey: d.idempotencyKey,
        status: 'PENDING'
      }
    });

    return sendJson(res, 200, {
      ok: true,
      donationId: created.donationId,
      transactionId: created.transactionId,
      receiptId: created.donationId,
      receiptNumber,
      paymentStatus: 'PENDING_VERIFICATION',
      messageHi: 'दान प्रविष्टि दर्ज हुई। एडमिन सत्यापन के बाद रसीद सक्रिय होगी।'
    });
  };
}

/**
 * 5. `reconcileOrRefundDonation` — Strict Admin-only reconciliation, manual verification, failure marking, or refund.
 */
function createReconcileOrRefundDonationHandler(deps = {}) {
  const verifyIdTokenFn = deps.verifyIdTokenFn || null;
  const lookupAdminRoleFn = deps.lookupAdminRoleFn || null;
  const fetchImpl = deps.fetchImpl || globalThis.fetch;
  const getRazorpayCredentials =
    deps.getRazorpayCredentials ||
    (() => ({
      keyId: process.env.RAZORPAY_KEY_ID || '',
      keySecret: process.env.RAZORPAY_KEY_SECRET || ''
    }));
  const store = deps.store;

  return async function handleReconcileOrRefundDonation(req, res) {
    applyCors(req, res);
    if (req.method === 'OPTIONS') return res.status(204).send('');
    if (req.method !== 'POST') return sendJson(res, 405, { ok: false, error: 'method_not_allowed' });

    const adminCheck = await verifyAdminCaller(req, verifyIdTokenFn, lookupAdminRoleFn);
    if (!adminCheck.authorized) {
      return sendJson(res, adminCheck.status, {
        ok: false,
        error: adminCheck.status === 401 ? 'unauthenticated' : 'admin_forbidden',
        messageHi: adminCheck.errorHi
      });
    }

    const body = req.body && typeof req.body === 'object' ? req.body : {};
    const donationId = String(body.donationId || '').trim();
    const rawAction = String(body.action || '').trim().toUpperCase();
    const action = rawAction === 'MARK_REFUNDED' ? 'REFUND' : rawAction;
    const reason = String(body.reason || '').trim().slice(0, 300);
    const externalRef = String(body.externalRef || body.refundRef || '').trim().slice(0, 120);

    if (!donationId || !['VERIFY', 'MARK_FAILED', 'RECONCILE', 'REFUND'].includes(action)) {
      return sendJson(res, 400, {
        ok: false,
        error: 'invalid_reconcile_request',
        messageHi: 'अमान्य पुनर्मिलान / रिफंड अनुरोध।'
      });
    }

    const existing = await store.getDonationById(donationId);
    if (!existing) {
      return sendJson(res, 404, { ok: false, error: 'donation_not_found', messageHi: 'दान रिकॉर्ड नहीं मिला।' });
    }

    if (action === 'VERIFY' || action === 'RECONCILE') {
      const verified = await store.markDonationVerifiedAndIssueReceipt({
        donationId,
        paymentId: externalRef || existing.paymentId,
        orderId: existing.orderId,
        paymentMode: existing.paymentMode || 'UPI',
        actorUid: adminCheck.uid,
        actorName: adminCheck.email || 'Admin',
        reconciliationStatus: 'MATCHED',
        auditSummary: `Admin ${action} donation ${donationId} (Ref: ${externalRef || existing.paymentProviderRef || '-'})`
      });
      return sendJson(res, 200, {
        ok: true,
        action,
        donationId,
        receiptId: donationId,
        paymentStatus: 'VERIFIED_SUCCESS',
        receiptNumber: verified.receiptNumber,
        messageHi: 'दान सत्यापित हुआ और रसीद जारी की गई।'
      });
    }

    if (action === 'MARK_FAILED') {
      await store.markDonationFailed({
        donationId,
        failureReason: reason || 'Rejected/Failed during Admin reconciliation',
        actorUid: adminCheck.uid,
        actorName: adminCheck.email || 'Admin'
      });
      return sendJson(res, 200, {
        ok: true,
        action,
        donationId,
        paymentStatus: 'FAILED',
        messageHi: 'दान स्थिति FAILED दर्ज की गई।'
      });
    }

    // action === 'REFUND'
    let refundRef = externalRef;
    if (existing.paymentMode === 'RAZORPAY' && existing.paymentId && !refundRef) {
      const { keyId, keySecret } = getRazorpayCredentials();
      const cleanKeyId = String(keyId || '').trim();
      const cleanKeySecret = String(keySecret || '').trim();
      if (cleanKeyId && cleanKeySecret && typeof fetchImpl === 'function') {
        const authHeader = 'Basic ' + Buffer.from(`${cleanKeyId}:${cleanKeySecret}`).toString('base64');
        const rzResp = await fetchImpl(
          `https://api.razorpay.com/v1/payments/${encodeURIComponent(existing.paymentId)}/refund`,
          {
            method: 'POST',
            headers: {
              'Content-Type': 'application/json',
              Authorization: authHeader
            },
            body: JSON.stringify({
              notes: { donationId, reason: reason || 'Admin refund' }
            })
          }
        );
        if (!rzResp.ok) {
          return sendJson(res, 502, {
            ok: false,
            error: 'RAZORPAY_REFUND_FAILED',
            messageHi: `Razorpay रिफंड असफल रहा (HTTP ${rzResp.status})।`
          });
        }
        const rzBody = await rzResp.json();
        refundRef = String(rzBody.id || existing.paymentId);
      }
    }

    await store.markDonationRefunded({
      donationId,
      refundRef: refundRef || existing.paymentProviderRef || 'MANUAL_REFUND',
      refundReason: reason || 'Admin processed refund',
      actorUid: adminCheck.uid,
      actorName: adminCheck.email || 'Admin'
    });
    return sendJson(res, 200, {
      ok: true,
      action: 'REFUND',
      donationId,
      paymentStatus: 'REFUNDED',
      refundRef: refundRef || 'MANUAL_REFUND',
      messageHi: 'रिफंड स्थिति सुरक्षित रूप से दर्ज की गई।'
    });
  };
}

let createDonationOrder = null;
let verifyDonationPayment = null;
let razorpayWebhook = null;
let submitUpiOrManualDonation = null;
let reconcileOrRefundDonation = null;

try {
  const { onRequest } = require('firebase-functions/v2/https');
  const { defineSecret } = require('firebase-functions/params');
  const functionsLogger = require('firebase-functions/logger');
  const admin = require('firebase-admin');
  const { getFirestore, FieldValue } = require('firebase-admin/firestore');

  if (!admin.apps.length) {
    admin.initializeApp();
  }

  const firestoreDb = getFirestore(admin.app(), FIRESTORE_DATABASE_ID);
  const store = createFirestorePaymentStore(firestoreDb, FieldValue);

  const razorpayKeyIdSecret = defineSecret('RAZORPAY_KEY_ID');
  const razorpayKeySecretSecret = defineSecret('RAZORPAY_KEY_SECRET');
  const razorpayWebhookSecret = defineSecret('RAZORPAY_WEBHOOK_SECRET');

  const verifyIdTokenFn = (idToken, checkRevoked) => admin.auth().verifyIdToken(idToken, checkRevoked);
  const verifyAppCheckFn = (token) => admin.appCheck().verifyToken(token);
  const lookupAdminRoleFn = async (uid) => {
    try {
      const adminSnap = await firestoreDb.collection('admins').doc(uid).get();
      if (adminSnap.exists && adminSnap.data()?.active !== false) return true;
      const snap = await firestoreDb.collection('users').doc(uid).get();
      return snap.exists && String(snap.data()?.role || '').toUpperCase() === 'ADMIN';
    } catch {
      return false;
    }
  };

  createDonationOrder = onRequest(
    {
      region: DEFAULT_REGION,
      invoker: 'public',
      timeoutSeconds: 60,
      secrets: [razorpayKeyIdSecret, razorpayKeySecretSecret],
      cors: false
    },
    createDonationOrderHandler({
      logger: functionsLogger,
      verifyIdTokenFn,
      verifyAppCheckFn,
      requireValidAppCheck: true,
      getRazorpayCredentials: () => ({
        keyId: razorpayKeyIdSecret.value() || '',
        keySecret: razorpayKeySecretSecret.value() || ''
      }),
      store
    })
  );

  verifyDonationPayment = onRequest(
    {
      region: DEFAULT_REGION,
      invoker: 'public',
      timeoutSeconds: 60,
      secrets: [razorpayKeySecretSecret],
      cors: false
    },
    verifyDonationPaymentHandler({
      logger: functionsLogger,
      verifyIdTokenFn,
      verifyAppCheckFn,
      requireValidAppCheck: true,
      getRazorpayKeySecret: () => razorpayKeySecretSecret.value() || '',
      store
    })
  );

  razorpayWebhook = onRequest(
    {
      region: DEFAULT_REGION,
      invoker: 'public',
      timeoutSeconds: 60,
      secrets: [razorpayWebhookSecret],
      cors: false
    },
    createRazorpayWebhookHandler({
      logger: functionsLogger,
      getWebhookSecret: () => razorpayWebhookSecret.value() || '',
      store
    })
  );

  submitUpiOrManualDonation = onRequest(
    {
      region: DEFAULT_REGION,
      invoker: 'public',
      timeoutSeconds: 60,
      cors: false
    },
    createSubmitUpiOrManualDonationHandler({
      verifyIdTokenFn,
      verifyAppCheckFn,
      requireValidAppCheck: true,
      store
    })
  );

  reconcileOrRefundDonation = onRequest(
    {
      region: DEFAULT_REGION,
      invoker: 'public',
      timeoutSeconds: 60,
      secrets: [razorpayKeyIdSecret, razorpayKeySecretSecret],
      cors: false
    },
    createReconcileOrRefundDonationHandler({
      verifyIdTokenFn,
      lookupAdminRoleFn,
      getRazorpayCredentials: () => ({
        keyId: razorpayKeyIdSecret.value() || '',
        keySecret: razorpayKeySecretSecret.value() || ''
      }),
      store
    })
  );
} catch {
  // Local Node test context exports factories directly
}

module.exports = {
  PROJECT_ID,
  FIRESTORE_DATABASE_ID,
  DEFAULT_REGION,
  ALLOWED_PURPOSES,
  sanitizeDonationInput,
  buildReceiptNumber,
  computeRazorpayPaymentSignature,
  verifyRazorpayPaymentSignature,
  verifyRazorpayWebhookSignature,
  createFirestorePaymentStore,
  createDonationOrderHandler,
  verifyDonationPaymentHandler,
  createRazorpayWebhookHandler,
  createSubmitUpiOrManualDonationHandler,
  createReconcileOrRefundDonationHandler,
  createDonationOrder,
  verifyDonationPayment,
  razorpayWebhook,
  submitUpiOrManualDonation,
  reconcileOrRefundDonation
};
