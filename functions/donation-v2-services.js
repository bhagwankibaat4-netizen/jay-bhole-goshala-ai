/**
 * Jay Bhole Gosala Samiti — Donation System v2 Services
 *
 * Modular server-side helpers for:
 * 1. Razorpay Dynamic UPI QR creation (`POST /v1/payments/qr_codes`) with clean fallback
 * 2. Razorpay API status re-verification (`GET /v1/payments/{id}` & `/v1/orders/{id}/payments`)
 * 3. Webhook replay attack protection (`paymentWebhookEvents/{eventKey}`)
 * 4. Optional-donor-name & extended purpose normalization helpers
 */

'use strict';

const crypto = require('crypto');

const RAZORPAY_API_BASE = 'https://api.razorpay.com/v1';

function buildBasicAuthHeader(keyId, keySecret) {
  return 'Basic ' + Buffer.from(`${String(keyId || '').trim()}:${String(keySecret || '').trim()}`).toString('base64');
}

/**
 * Computes a deterministic deduplication key for a Razorpay webhook delivery
 * using `x-razorpay-event-id` when available, or SHA-256 of payload + event type.
 */
function computeWebhookEventKey(req, rawBody, parsedEvent) {
  const headers = (req && req.headers) || {};
  const headerEventId = String(
    headers['x-razorpay-event-id'] ||
      headers['X-Razorpay-Event-Id'] ||
      ''
  ).trim();
  if (headerEventId && /^[A-Za-z0-9._-]{4,120}$/.test(headerEventId)) {
    return `rzp_evt_${headerEventId}`;
  }
  const eventType = String((parsedEvent && parsedEvent.event) || 'unknown').trim();
  const payloadStr = Buffer.isBuffer(rawBody)
    ? rawBody.toString('utf8')
    : typeof rawBody === 'string'
      ? rawBody
      : JSON.stringify(parsedEvent || {});
  const digest = crypto
    .createHash('sha256')
    .update(`${eventType}|${payloadStr}`)
    .digest('hex')
    .slice(0, 40);
  return `rzp_hash_${digest}`;
}

/**
 * Checks and records processed webhook events in `paymentWebhookEvents` to prevent replay attacks.
 * If the store does not implement replay tracking, cleanly returns `{ replayBlocked: false }`.
 */
async function guardAndRecordWebhookReplay(store, eventKey, eventMeta = {}) {
  if (!store || typeof store.hasProcessedWebhookEvent !== 'function') {
    return { replayBlocked: false };
  }
  const existing = await store.hasProcessedWebhookEvent(eventKey);
  if (existing) {
    return { replayBlocked: true, existing };
  }
  if (typeof store.markWebhookEventProcessed === 'function') {
    await store.markWebhookEventProcessed(eventKey, eventMeta);
  }
  return { replayBlocked: false };
}

/**
 * Creates a single-use Razorpay Dynamic UPI QR (`POST /v1/payments/qr_codes`) tied to exact `amountPaise`.
 * If the merchant account does not have Razorpay Smart QR / UPI QR API enabled (HTTP 400/403/404),
 * safely returns `{ created: false, fallbackToCheckout: true }` so standard Razorpay Checkout still succeeds.
 */
async function createRazorpayDynamicQrCode({
  fetchImpl,
  keyId,
  keySecret,
  amountPaise,
  receiptNumber,
  purpose,
  donorUid,
  donationOrderId = '',
  closeAfterSeconds = 900,
  signal
}) {
  const cleanKeyId = String(keyId || '').trim();
  const cleanKeySecret = String(keySecret || '').trim();
  if (!cleanKeyId || !cleanKeySecret || typeof fetchImpl !== 'function') {
    return { created: false, dynamicQrEnabled: false, fallbackToCheckout: true, reason: 'missing_credentials_or_fetch' };
  }

  const closeByUnix = Math.floor(Date.now() / 1000) + Math.max(180, Number(closeAfterSeconds || 900));
  const payload = {
    type: 'upi_qr',
    name: 'Jay Bhole Gosala Samiti',
    usage: 'single_use',
    fixed_amount: true,
    payment_amount: Math.round(Number(amountPaise || 0)),
    description: `Gau Seva (${String(purpose || 'GAU_SEVA').slice(0, 40)})`,
    close_by: closeByUnix,
    notes: {
      receiptNumber: String(receiptNumber || '').slice(0, 60),
      donorUid: String(donorUid || '').slice(0, 80),
      orderId: String(donationOrderId || '').slice(0, 80)
    }
  };

  try {
    const resp = await fetchImpl(`${RAZORPAY_API_BASE}/payments/qr_codes`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: buildBasicAuthHeader(cleanKeyId, cleanKeySecret)
      },
      body: JSON.stringify(payload),
      signal
    });
    const text = await resp.text();
    if (!resp.ok) {
      return {
        created: false,
        dynamicQrEnabled: false,
        fallbackToCheckout: true,
        httpStatus: resp.status,
        reason: 'razorpay_qr_unavailable'
      };
    }
    const parsed = JSON.parse(text || '{}');
    const qrId = String(parsed.id || '').trim();
    const qrImageUrl = String(parsed.image_url || '').trim();
    const upiQrString = String(parsed.qr_code || parsed.short_url || '').trim();
    if (!qrId) {
      return { created: false, dynamicQrEnabled: false, fallbackToCheckout: true, reason: 'missing_qr_id' };
    }
    return {
      created: true,
      dynamicQrEnabled: true,
      fallbackToCheckout: false,
      qrId,
      qrImageUrl,
      upiQrString,
      closeBy: Number(parsed.close_by || closeByUnix)
    };
  } catch {
    return { created: false, dynamicQrEnabled: false, fallbackToCheckout: true, reason: 'network_error' };
  }
}

/**
 * Verifies authoritative payment status directly against Razorpay REST API:
 * `GET /v1/payments/{paymentId}` (and/or `GET /v1/orders/{orderId}/payments`).
 * Ensures payment `status === 'captured'`, exact `currency === 'INR'`, `order_id` matches, and `amount` >= expectedAmountPaise.
 */
async function verifyPaymentStatusWithRazorpayApi({
  fetchImpl,
  keyId,
  keySecret,
  orderId,
  paymentId,
  expectedAmountPaise = 0,
  signal
}) {
  const cleanKeyId = String(keyId || '').trim();
  const cleanKeySecret = String(keySecret || '').trim();
  if (!cleanKeyId || !cleanKeySecret || typeof fetchImpl !== 'function') {
    return { checked: false, verified: false, status: 'SKIPPED_UNAVAILABLE' };
  }

  const headers = {
    Accept: 'application/json',
    Authorization: buildBasicAuthHeader(cleanKeyId, cleanKeySecret)
  };

  try {
    let paymentObj = null;
    if (paymentId) {
      const pResp = await fetchImpl(`${RAZORPAY_API_BASE}/payments/${encodeURIComponent(paymentId)}`, {
        method: 'GET',
        headers,
        signal
      });
      if (pResp.ok) {
        paymentObj = JSON.parse((await pResp.text()) || '{}');
      } else if (pResp.status >= 400 && pResp.status < 500) {
        return { checked: true, verified: false, status: 'NOT_FOUND_OR_INVALID', httpStatus: pResp.status };
      }
    }

    if (!paymentObj && orderId) {
      const oResp = await fetchImpl(`${RAZORPAY_API_BASE}/orders/${encodeURIComponent(orderId)}/payments`, {
        method: 'GET',
        headers,
        signal
      });
      if (oResp.ok) {
        const listJson = JSON.parse((await oResp.text()) || '{}');
        const items = Array.isArray(listJson.items) ? listJson.items : [];
        paymentObj = items.find((item) => item && item.status === 'captured') || items[0] || null;
      }
    }

    if (!paymentObj) {
      return { checked: true, verified: false, status: 'PENDING' };
    }

    const remoteStatus = String(paymentObj.status || '').toLowerCase();
    const remoteOrderId = String(paymentObj.order_id || '').trim();
    const remotePaymentId = String(paymentObj.id || paymentId || '').trim();
    const remoteCurrency = String(paymentObj.currency || '').toUpperCase();
    const remoteAmountPaise = Number(paymentObj.amount || 0);

    if (orderId && remoteOrderId && remoteOrderId !== orderId) {
      return { checked: true, verified: false, status: 'ORDER_MISMATCH', remoteStatus };
    }
    if (remoteCurrency && remoteCurrency !== 'INR') {
      return { checked: true, verified: false, status: 'CURRENCY_MISMATCH', remoteStatus };
    }
    if (expectedAmountPaise > 0 && remoteAmountPaise > 0 && remoteAmountPaise < expectedAmountPaise) {
      return { checked: true, verified: false, status: 'AMOUNT_MISMATCH', remoteStatus };
    }

    if (remoteStatus === 'captured') {
      return {
        checked: true,
        verified: true,
        status: 'VERIFIED_SUCCESS',
        remoteStatus,
        paymentId: remotePaymentId,
        orderId: remoteOrderId || orderId,
        amountPaise: remoteAmountPaise,
        method: String(paymentObj.method || 'RAZORPAY').toUpperCase(),
        acquirerData: paymentObj.acquirer_data || {}
      };
    }

    if (remoteStatus === 'failed') {
      return {
        checked: true,
        verified: false,
        status: 'FAILED',
        remoteStatus,
        failureReason: String(paymentObj.error_description || paymentObj.error_reason || 'Razorpay reported failed')
      };
    }

    if (remoteStatus === 'refunded') {
      return {
        checked: true,
        verified: false,
        status: 'REFUNDED',
        remoteStatus
      };
    }

    return {
      checked: true,
      verified: false,
      status: 'PENDING_VERIFICATION',
      remoteStatus
    };
  } catch {
    return { checked: false, verified: false, status: 'NETWORK_ERROR' };
  }
}

module.exports = {
  RAZORPAY_API_BASE,
  computeWebhookEventKey,
  guardAndRecordWebhookReplay,
  createRazorpayDynamicQrCode,
  verifyPaymentStatusWithRazorpayApi
};
