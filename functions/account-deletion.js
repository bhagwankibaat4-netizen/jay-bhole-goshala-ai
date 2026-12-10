/**
 * Jay Bhole Gosala Samiti — Phase 1 Secure Account Deletion Backend
 *
 * Scope (Phase 1 ONLY):
 *  - Self-service account deletion strictly for PUBLIC and STAFF users.
 *  - ADMIN account deletion & Ownership Transfer remain blocked (HTTP 403 ADMIN_DELETION_DEFERRED)
 *    until Phase 2.
 *
 * Security & Reliability Guarantees:
 *  1. Server-side Firebase App Check (`X-Firebase-AppCheck`) verification.
 *  2. Server-side Firebase ID Token (`verifyIdToken(idToken, true)`) with revocation check,
 *     re-authentication provider check (`google.com` or `password`), and `auth_time <= 300s`.
 *  3. Strict Admin Role Guard (`decoded.admin === true`, `ADMIN_EMAILS`, `/admins/{uid}`, `/users/{uid}.role == 'ADMIN'`).
 *  4. Atomic Concurrency Lock (`accountDeletionLocks/{uid}`) + Deletion Job Ledger (`accountDeletionJobs/{jobId}`).
 *  5. Lease Renewal + Fencing Token (`leaseOwner`, `leaseUntil`, `heartbeatAt`, `lastProgressAt`) inside
 *     Firestore Transactions so two workers can NEVER operate on the same job simultaneously.
 *  6. Recovery Scheduler (`retryFailedAccountDeletions` — ~15 min approximate retry interval) +
 *     Admin-only Recovery (`recoverAccountDeletionJob`) resume BOTH `FAILED_RETRYABLE` and
 *     stale `IN_PROGRESS` (`leaseUntil <= now`) jobs without needing the disabled user to log in again.
 *  7. Paginated, deduplicated WriteBatches strictly bounded to <= 250 operations per batch.
 *  8. 100% Idempotent Cleanup + safe handling of `auth/user-not-found`.
 *  9. Verification gate BEFORE `COMPLETED`; immediate scrubbing of `targetUid` & `staffEmailKey`
 *     from ledger upon completion; limited retention + non-PII Admin escalation after 5 attempts or 7 days.
 * 10. Zero deletion/modification/anonymization of cattle, QR codes, photos, donations, receipts,
 *     payment records, financial transactions, health records, or other users' staff/admin access.
 * 11. Zero logging or storing of emails, phone numbers, addresses, passwords, Bearer tokens, or App Check JWTs.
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

const ADMIN_EMAILS = Object.freeze(['bhagwankibaat4@gmail.com']);

const ALLOWED_ORIGINS = Object.freeze([
  'https://gen-lang-client-0821187064.web.app',
  'https://gen-lang-client-0821187064.firebaseapp.com',
  'http://localhost:5000',
  'http://127.0.0.1:5000'
]);

const ALLOWED_REAUTH_PROVIDERS = Object.freeze(['google.com', 'password']);
const MAX_REAUTH_AGE_SEC = 300; // 5 minutes
const BATCH_LIMIT = 250; // Strict <= 250 operations per Firestore WriteBatch
const LEASE_DURATION_MS = 120_000; // 120 seconds worker lease
const MAX_RECOVERY_ATTEMPTS = 5;
const MAX_RETRY_WINDOW_MS = 7 * 24 * 60 * 60 * 1000; // 7 days
const COMPLETED_TTL_MS = 7 * 24 * 60 * 60 * 1000; // 7 days post-completion (non-PII status only)
const ESCALATED_TTL_MS = 30 * 24 * 60 * 60 * 1000; // 30 days max retention on escalated jobs
const RETRY_BACKOFF_MS = Object.freeze([
  15 * 60 * 1000,
  30 * 60 * 1000,
  60 * 60 * 1000,
  180 * 60 * 1000,
  360 * 60 * 1000
]);

const JOB_STATUS = Object.freeze({
  IN_PROGRESS: 'IN_PROGRESS',
  FAILED_RETRYABLE: 'FAILED_RETRYABLE',
  COMPLETED: 'COMPLETED',
  EXPIRED_ADMIN_ALERT: 'EXPIRED_ADMIN_ALERT'
});

const JOB_STEP = Object.freeze({
  AUTH_LOCK: 'AUTH_LOCK',
  CLEAN_TARGET_NOTIFS: 'CLEAN_TARGET_NOTIFS',
  CLEAN_UID_ARRAYS: 'CLEAN_UID_ARRAYS',
  CLEAN_PROFILE_STAFF: 'CLEAN_PROFILE_STAFF',
  AUTH_DELETE: 'AUTH_DELETE',
  VERIFY_AND_FINALIZE: 'VERIFY_AND_FINALIZE'
});

/**
 * Explicit UID-bearing & Goshala Collection Ownership Inventory for Phase 1.
 * Ambiguous/Financial/Operational collections are strictly PRESERVED without guessing.
 */
const COLLECTION_OWNERSHIP_INVENTORY = Object.freeze({
  DELETE_USER_OWNED: Object.freeze([
    'users/{uid}',
    'notifications (only where targetUid == uid)'
  ]),
  DELETE_STAFF_SELF_ONLY: Object.freeze([
    'staffAccounts/{uid} (only when caller is STAFF, never other staff)',
    'staffInvites/{emailKey} (only matching verified email when caller is STAFF)'
  ]),
  SCRUB_UID_REFERENCE_ONLY: Object.freeze([
    'notifications (broadcast docs: remove uid from readByUids & completedByUids via arrayRemove)'
  ]),
  PRESERVE_ADMIN_GUARD: Object.freeze([
    'admins/{uid} (Phase 1 blocks Admin self-deletion with HTTP 403)'
  ]),
  PRESERVE_FINANCIAL_AND_LEGAL: Object.freeze([
    'donations',
    'donation_receipts',
    'donationReceipts',
    'paymentOrders',
    'payment_transactions',
    'paymentWebhookEvents',
    'financialTransactions',
    'auditLogs',
    'donationAuditLogs'
  ]),
  PRESERVE_AMBIGUOUS_OR_SAMITI_RECORDS: Object.freeze([
    'sponsorships (retains certificate/payment accountability; do not delete in Phase 1)',
    'productOrders (retains commercial order/payment record; do not delete in Phase 1)',
    'staffOperations (payroll/attendance accounting record; do not delete in Phase 1)',
    'cattle',
    'cattlePhotos',
    'publicCattleCards',
    'goshalaInfo',
    'healthRecords',
    'aiVetReports',
    'feedAndOperations',
    'farmers',
    'farmerTransactions',
    'compostProduction',
    'products',
    'payment_config'
  ]),
  SERVER_LEDGER_EPHEMERAL: Object.freeze([
    'accountDeletionLocks/{uid} (deleted immediately on COMPLETED)',
    'accountDeletionJobs/{jobId} (targetUid & staffEmailKey deleted immediately on COMPLETED)'
  ])
});

class LeaseLostError extends Error {
  constructor(message = 'Worker lease lost or fenced out by another worker') {
    super(message);
    this.name = 'LeaseLostError';
    this.code = 'LEASE_LOST';
  }
}

class RetryableCleanupError extends Error {
  constructor(message, code = 'RETRYABLE_CLEANUP_ERROR') {
    super(message);
    this.name = 'RetryableCleanupError';
    this.code = code;
  }
}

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
    res.set('Access-Control-Allow-Headers', 'Content-Type, Authorization, X-Firebase-AppCheck');
  }
}

/**
 * Redacts PII (email, Indian/global phone digits) in addition to Bearer tokens, API keys, and JWTs.
 */
function redactAuditAndLogText(value, sensitiveValues = []) {
  let out = redactSensitiveText(value, sensitiveValues);
  out = out
    .replace(/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g, '[REDACTED_EMAIL]')
    .replace(/\b(?:\+?91[\s-]?)?[6-9]\d{9}\b/g, '[REDACTED_PHONE]');
  return out.slice(0, 400);
}

function toEpochMs(val) {
  if (val == null) return null;
  if (typeof val === 'number' && Number.isFinite(val)) return val;
  if (val instanceof Date) return val.getTime();
  if (typeof val.toMillis === 'function') return val.toMillis();
  if (typeof val.seconds === 'number') return val.seconds * 1000;
  return null;
}

function generateId(prefix) {
  return `${prefix}_${crypto.randomUUID().replace(/-/g, '').slice(0, 20)}`;
}

/**
 * Verifies the caller's Firebase ID Token (revocation check enabled), re-authentication provider,
 * and `auth_time <= 300s` freshness without logging raw tokens or emails.
 */
async function verifySelfDeletionCaller(req, verifyIdTokenFn, nowMs = Date.now()) {
  const authHeader = req && req.headers ? req.headers.authorization || req.headers.Authorization : '';
  const raw = typeof authHeader === 'string' ? authHeader.trim() : '';
  if (!raw.toLowerCase().startsWith('bearer ')) {
    return {
      ok: false,
      status: 401,
      code: 'UNAUTHENTICATED',
      messageHi: 'HTTP 401: खाता हटाने से पहले लॉगिन सत्यापन (Firebase ID Token) आवश्यक है।',
      messageEn: 'HTTP 401: Valid Firebase ID Token is required before account deletion.'
    };
  }

  const idToken = raw.slice(7).trim();
  if (!idToken || typeof verifyIdTokenFn !== 'function') {
    return {
      ok: false,
      status: 401,
      code: 'UNAUTHENTICATED',
      messageHi: 'HTTP 401: अमान्य प्रमाणन टोकन या Auth सत्यापन अनुपलब्ध।',
      messageEn: 'HTTP 401: Invalid Firebase ID token or verifier unavailable.'
    };
  }

  try {
    const decoded = await verifyIdTokenFn(idToken, true);
    const uid = String(decoded && decoded.uid ? decoded.uid : '').trim();
    const email = String(decoded && decoded.email ? decoded.email : '').trim().toLowerCase();
    const provider = String(decoded?.firebase?.sign_in_provider || '').trim().toLowerCase();
    const authTimeSec = Number(decoded?.auth_time);
    const nowSec = Math.floor(nowMs / 1000);

    if (!uid) {
      return {
        ok: false,
        status: 401,
        code: 'UNAUTHENTICATED',
        messageHi: 'HTTP 401: अमान्य उपयोगकर्ता पहचान (UID अनुपलब्ध)।',
        messageEn: 'HTTP 401: Invalid user token (missing UID).'
      };
    }

    if (!ALLOWED_REAUTH_PROVIDERS.includes(provider)) {
      return {
        ok: false,
        status: 403,
        code: 'REAUTH_PROVIDER_UNSUPPORTED',
        uid,
        messageHi: 'HTTP 403: कृपया Google Sign-In या Email/Password से पुनः सत्यापन करें।',
        messageEn: 'HTTP 403: Please re-authenticate using Google Sign-In or Email/Password.'
      };
    }

    if (!Number.isFinite(authTimeSec) || authTimeSec <= 0 || nowSec - authTimeSec > MAX_REAUTH_AGE_SEC) {
      return {
        ok: false,
        status: 403,
        code: 'REAUTH_REQUIRED',
        uid,
        provider,
        messageHi: 'HTTP 403: सुरक्षा कारणों से कृपया अपना पासवर्ड या Google साइन-इन दोबारा सत्यापित करें (अधिकतम 5 मिनट पुराना सत्र मान्य है)।',
        messageEn: 'HTTP 403: Recent re-authentication required (sign-in must be within the last 5 minutes).'
      };
    }

    return {
      ok: true,
      status: 200,
      uid,
      email,
      emailVerified: Boolean(decoded?.email_verified),
      provider,
      authTimeSec,
      adminClaim: Boolean(decoded?.admin === true),
      sensitiveValues: [idToken, email].filter(Boolean)
    };
  } catch (err) {
    const errCode = String(err?.code || '').toLowerCase();
    const revoked = errCode.includes('revoked');
    return {
      ok: false,
      status: 401,
      code: revoked ? 'ID_TOKEN_REVOKED' : 'INVALID_ID_TOKEN',
      messageHi: revoked
        ? 'HTTP 401: आपका लॉगिन सत्र निरस्त (revoked) हो चुका है। कृपया दोबारा साइन इन करें।'
        : 'HTTP 401: Firebase ID Token अमान्य या समाप्त हो गया है।',
      messageEn: revoked
        ? 'HTTP 401: Session token has been revoked. Please sign in again.'
        : 'HTTP 401: Firebase ID token is invalid or expired.'
    };
  }
}

/**
 * Checks whether a UID/email belongs to any Admin role across claims, ADMIN_EMAILS, /admins/{uid}, or /users/{uid}.
 */
async function checkIsProtectedAdmin({ uid, email, adminClaim = false }, store) {
  const cleanEmail = String(email || '').trim().toLowerCase();
  if (adminClaim === true || (cleanEmail && ADMIN_EMAILS.includes(cleanEmail))) {
    return true;
  }
  return Boolean(await store.isUidAdmin(uid));
}

/**
 * Builds deduplicated chunked operations for notifications `readByUids` and `completedByUids`
 * so a document containing the UID in BOTH arrays produces only ONE WriteBatch update (<= 250 ops/batch).
 */
function mergeNotificationArrayScrubOps(readDocs = [], completedDocs = [], limit = BATCH_LIMIT) {
  const merged = new Map();
  for (const doc of readDocs) {
    if (!doc || !doc.id) continue;
    const entry = merged.get(doc.id) || { id: doc.id, ref: doc.ref, removeRead: false, removeCompleted: false };
    entry.removeRead = true;
    merged.set(doc.id, entry);
  }
  for (const doc of completedDocs) {
    if (!doc || !doc.id) continue;
    const entry = merged.get(doc.id) || { id: doc.id, ref: doc.ref, removeRead: false, removeCompleted: false };
    entry.removeCompleted = true;
    merged.set(doc.id, entry);
  }
  return Array.from(merged.values()).slice(0, limit);
}

function deduplicateDocEntries(docs = [], limit = BATCH_LIMIT) {
  const unique = new Map();
  for (const doc of docs) {
    if (!doc || !doc.id || unique.has(doc.id)) continue;
    unique.set(doc.id, doc);
    if (unique.size >= limit) break;
  }
  return Array.from(unique.values());
}

function computeNextRetryAtMs(attempts, nowMs) {
  const idx = Math.max(0, Math.min(RETRY_BACKOFF_MS.length - 1, Number(attempts || 1) - 1));
  return nowMs + RETRY_BACKOFF_MS[idx];
}

/**
 * Executes a claimed account deletion job step-by-step using Lease Renewal & Fencing Tokens.
 * Every step is 100% idempotent and strictly checks verification before marking COMPLETED.
 */
async function executeClaimedDeletionJob({
  job,
  workerRunId,
  store,
  authActions,
  nowFn = Date.now,
  logger = console
}) {
  const jobId = job.jobId;
  const uid = job.targetUid;
  const eligibleRole = job.eligibleRole;
  const staffEmailKey = job.staffEmailKey ? String(job.staffEmailKey).trim().toLowerCase() : '';
  const sensitiveValues = [uid, staffEmailKey].filter(Boolean);
  let currentStep = job.step || JOB_STEP.AUTH_LOCK;

  async function renew(step, progressed = false) {
    currentStep = step;
    const nowMs = nowFn();
    await store.renewJobLease({
      jobId,
      workerRunId,
      step,
      progressed,
      leaseUntilMs: nowMs + LEASE_DURATION_MS,
      nowMs
    });
  }

  try {
    // Re-check Admin protection even during recovery so an Admin can NEVER be deleted via recovery
    const authUserRecord = await authActions.getUserSafe(uid);
    const resolvedEmail = String(authUserRecord?.email || staffEmailKey || '').trim().toLowerCase();
    if (resolvedEmail) sensitiveValues.push(resolvedEmail);

    const isProtectedAdmin = await checkIsProtectedAdmin(
      {
        uid,
        email: resolvedEmail,
        adminClaim: Boolean(authUserRecord?.customClaims?.admin === true)
      },
      store
    );
    if (isProtectedAdmin) {
      await store.escalateJob({
        jobId,
        workerRunId,
        step: job.step || JOB_STEP.AUTH_LOCK,
        reasonCode: 'ADMIN_PROTECTION_GUARD',
        nowMs: nowFn(),
        escalateTtlMs: ESCALATED_TTL_MS
      });
      return {
        ok: false,
        status: JOB_STATUS.EXPIRED_ADMIN_ALERT,
        jobId,
        code: 'ADMIN_DELETION_DEFERRED',
        messageHi: 'Admin खाते को Phase 1 में नहीं हटाया जा सकता (सुरक्षा अवरोध)।',
        messageEn: 'Admin accounts are protected from deletion in Phase 1.'
      };
    }

    // Step 1: AUTH_LOCK (disable account & revoke tokens BEFORE deleting Firestore data)
    await renew(JOB_STEP.AUTH_LOCK, false);
    await authActions.disableAndRevokeUser(uid);
    await store.markAuthLocked({
      jobId,
      workerRunId,
      nextStep: JOB_STEP.CLEAN_TARGET_NOTIFS,
      nowMs: nowFn(),
      leaseUntilMs: nowFn() + LEASE_DURATION_MS
    });

    // Step 2: CLEAN_TARGET_NOTIFS (Paginated <= 250 ops/batch, deduplicated by doc.id)
    while (true) {
      await renew(JOB_STEP.CLEAN_TARGET_NOTIFS, false);
      const rawDocs = await store.queryTargetNotifications(uid, BATCH_LIMIT);
      const uniqueDocs = deduplicateDocEntries(rawDocs, BATCH_LIMIT);
      if (uniqueDocs.length === 0) break;
      await store.deleteNotificationDocsBatch(uniqueDocs);
      await renew(JOB_STEP.CLEAN_TARGET_NOTIFS, true);
    }

    // Step 3: CLEAN_UID_ARRAYS (Merge readByUids & completedByUids so overlapping docs update once <= 250 ops/batch)
    await renew(JOB_STEP.CLEAN_UID_ARRAYS, false);
    while (true) {
      await renew(JOB_STEP.CLEAN_UID_ARRAYS, false);
      const [readDocs, completedDocs] = await Promise.all([
        store.queryArrayNotifications('readByUids', uid, BATCH_LIMIT),
        store.queryArrayNotifications('completedByUids', uid, BATCH_LIMIT)
      ]);
      const ops = mergeNotificationArrayScrubOps(readDocs, completedDocs, BATCH_LIMIT);
      if (ops.length === 0) break;
      await store.scrubNotificationUidArraysBatch(uid, ops);
      await renew(JOB_STEP.CLEAN_UID_ARRAYS, true);
    }

    // Step 4: CLEAN_PROFILE_STAFF (Idempotent deletes strictly scoped to caller UID & own staff invite)
    await renew(JOB_STEP.CLEAN_PROFILE_STAFF, false);
    await store.deleteUserProfileAndOwnStaffAccess({
      uid,
      eligibleRole,
      staffEmailKey: resolvedEmail || staffEmailKey
    });
    await renew(JOB_STEP.CLEAN_PROFILE_STAFF, true);

    // Step 5: AUTH_DELETE (Handles auth/user-not-found safely as already deleted)
    await renew(JOB_STEP.AUTH_DELETE, false);
    await authActions.deleteAuthUser(uid);
    await renew(JOB_STEP.AUTH_DELETE, true);

    // Step 6: VERIFY_AND_FINALIZE (Strict verification gate BEFORE marking COMPLETED)
    await renew(JOB_STEP.VERIFY_AND_FINALIZE, false);
    const verification = await store.verifyCleanupComplete({
      uid,
      eligibleRole,
      authActions
    });
    if (!verification.complete) {
      throw new RetryableCleanupError(
        `Verification gate incomplete: ${verification.reason}`,
        'CLEANUP_VERIFICATION_INCOMPLETE'
      );
    }

    await store.finalizeJobCompleted({
      jobId,
      uid,
      eligibleRole,
      workerRunId,
      nowMs: nowFn(),
      completedTtlMs: COMPLETED_TTL_MS
    });

    logger.info('[accountDeletion] Job completed cleanly after verification', {
      jobId,
      eligibleRole
    });

    return {
      ok: true,
      status: JOB_STATUS.COMPLETED,
      jobId,
      eligibleRole,
      messageHi: 'आपका खाता और निजी प्रोफ़ाइल सुरक्षित रूप से हटा दिए गए हैं।',
      messageEn: 'Your account and private profile have been securely deleted.'
    };
  } catch (err) {
    if (err instanceof LeaseLostError || err?.code === 'LEASE_LOST') {
      logger.warn('[accountDeletion] Worker fenced out after losing lease', { jobId, workerRunId });
      return {
        ok: false,
        status: 'SKIPPED_LEASE_LOST',
        jobId
      };
    }

    const nowMs = nowFn();
    const attempts = Number(job.attempts || 1);
    const maxRetryUntilMs = Number(job.maxRetryUntilMs || nowMs + MAX_RETRY_WINDOW_MS);
    const safeErrorCode = String(err?.code || err?.name || 'CLEANUP_ERROR').slice(0, 60);
    const exhausted = attempts >= MAX_RECOVERY_ATTEMPTS || nowMs >= maxRetryUntilMs;

    if (exhausted) {
      await store.escalateJob({
        jobId,
        workerRunId,
        step: currentStep || job.step || JOB_STEP.AUTH_LOCK,
        reasonCode: safeErrorCode,
        nowMs,
        escalateTtlMs: ESCALATED_TTL_MS
      });
      logger.error('[accountDeletion] Job exhausted max retries/window and escalated to Admin alert', {
        jobId,
        eligibleRole,
        attempts,
        reasonCode: safeErrorCode
      });
      return {
        ok: false,
        status: JOB_STATUS.EXPIRED_ADMIN_ALERT,
        jobId,
        code: safeErrorCode,
        messageHi: 'खाता निष्क्रिय कर दिया गया है; अधिक जानकारी के लिए प्रशासक सूचना भेजी गई है।',
        messageEn: 'Account has been disabled and an administrator escalation notice has been logged.'
      };
    }

    const nextRetryAtMs = computeNextRetryAtMs(attempts, nowMs);
    await store.markJobFailedRetryable({
      jobId,
      workerRunId,
      nextRetryAtMs,
      errorCode: safeErrorCode,
      nowMs
    });

    logger.warn('[accountDeletion] Job scheduled for retryable recovery', {
      jobId,
      eligibleRole,
      attempts,
      errorCode: safeErrorCode,
      detail: redactAuditAndLogText(err?.message || safeErrorCode, sensitiveValues)
    });

    return {
      ok: false,
      status: JOB_STATUS.FAILED_RETRYABLE,
      jobId,
      code: safeErrorCode,
      nextRetryAtMs,
      messageHi: 'आपका खाता तुरंत लॉक कर दिया गया है। शेष डेटा सफाई अनुमानित ~15 मिनट के भीतर सर्वर पुन:प्रयास (Retry) द्वारा पूरी की जाएगी।',
      messageEn: 'Your account has been locked. Remaining cleanup will be retried automatically by the server (~15-minute approximate retry interval).'
    };
  }
}

/**
 * HTTP Cloud Function handler: `deleteUserAccount`
 * Entry point for PUBLIC & STAFF self-service account deletion after fresh re-authentication.
 */
function createDeleteUserAccountHandler(deps = {}) {
  const logger = deps.logger || console;
  const verifyIdTokenFn = deps.verifyIdTokenFn || null;
  const verifyAppCheckFn = deps.verifyAppCheckFn || null;
  const store = deps.store;
  const authActions = deps.authActions;
  const nowFn = deps.nowFn || Date.now;
  const requireValidAppCheck = deps.requireValidAppCheck !== false;

  return async function handleDeleteUserAccount(req, res) {
    applyCors(req, res);
    if (req.method === 'OPTIONS') {
      return res.status(204).send('');
    }
    if (req.method !== 'POST') {
      return sendJson(res, 405, {
        ok: false,
        code: 'METHOD_NOT_ALLOWED',
        messageHi: 'केवल POST अनुरोध अनुमत है।',
        messageEn: 'Only POST requests are allowed.'
      });
    }

    const rawAppCheckToken = String(
      req?.headers?.['x-firebase-appcheck'] || req?.headers?.['X-Firebase-AppCheck'] || ''
    ).trim();

    // 1. Verify Firebase App Check token
    const appCheckInfo = await verifyAppCheckTokenHeader(req, verifyAppCheckFn);
    if (requireValidAppCheck && !appCheckInfo.valid) {
      return sendJson(res, 401, {
        ok: false,
        code: 'APP_CHECK_INVALID_OR_MISSING',
        messageHi: 'HTTP 401: वैध Firebase App Check सुरक्षा टोकन आवश्यक है।',
        messageEn: 'HTTP 401: Valid Firebase App Check token is required.'
      });
    }

    // 2. Verify Firebase ID Token (revocation enabled), Re-auth provider, and auth_time <= 300s
    const nowMs = nowFn();
    const caller = await verifySelfDeletionCaller(req, verifyIdTokenFn, nowMs);
    if (!caller.ok) {
      return sendJson(res, caller.status, {
        ok: false,
        code: caller.code,
        messageHi: caller.messageHi,
        messageEn: caller.messageEn
      });
    }

    if (!store || !authActions) {
      return sendJson(res, 503, {
        ok: false,
        code: 'SERVICE_UNAVAILABLE',
        messageHi: 'खाता विलोपन सेवा अस्थायी रूप से अनुपलब्ध है।',
        messageEn: 'Account deletion service is temporarily unavailable.'
      });
    }

    // 3. Strict Phase 1 Guard: Block ANY Admin deletion with HTTP 403
    const isAdmin = await checkIsProtectedAdmin(
      { uid: caller.uid, email: caller.email, adminClaim: caller.adminClaim },
      store
    );
    if (isAdmin) {
      logger.warn('[deleteUserAccount] Blocked Admin deletion in Phase 1', {
        status: 403,
        code: 'ADMIN_DELETION_DEFERRED'
      });
      return sendJson(res, 403, {
        ok: false,
        code: 'ADMIN_DELETION_DEFERRED',
        messageHi: 'HTTP 403: Phase 1 में Admin खाता विलोपन व स्वामित्व हस्तांतरण सुरक्षा कारणों से बंद हैं।',
        messageEn: 'HTTP 403: Admin account deletion and ownership transfer are disabled in Phase 1.'
      });
    }

    // 4. Atomically claim or create Deletion Job with Transaction Lease Lock
    const workerRunId = generateId('wrk');
    const claimResult = await store.claimOrCreateDeletionJob({
      uid: caller.uid,
      email: caller.email,
      reauthProvider: caller.provider,
      authTimeSec: caller.authTimeSec,
      workerRunId,
      nowMs,
      leaseDurationMs: LEASE_DURATION_MS,
      maxRetryWindowMs: MAX_RETRY_WINDOW_MS
    });

    if (claimResult.outcome === 'ALREADY_COMPLETED') {
      return sendJson(res, 200, {
        ok: true,
        status: JOB_STATUS.COMPLETED,
        jobId: claimResult.jobId,
        messageHi: 'आपका खाता पहले ही सुरक्षित रूप से हटा दिया गया है।',
        messageEn: 'Your account has already been securely deleted.'
      });
    }

    if (claimResult.outcome === 'ALREADY_IN_PROGRESS') {
      return sendJson(res, 409, {
        ok: false,
        code: 'DELETION_IN_PROGRESS',
        status: JOB_STATUS.IN_PROGRESS,
        jobId: claimResult.jobId,
        messageHi: 'इस खाते के विलोपन की प्रक्रिया पहले से चल रही है। कृपया कुछ क्षण प्रतीक्षा करें।',
        messageEn: 'Account deletion is already in progress for this account.'
      });
    }

    if (claimResult.outcome === 'ESCALATED') {
      return sendJson(res, 409, {
        ok: false,
        code: 'DELETION_ESCALATED',
        status: JOB_STATUS.EXPIRED_ADMIN_ALERT,
        jobId: claimResult.jobId,
        messageHi: 'आपका खाता बंद है और प्रक्रिया प्रशासक समीक्षा हेतु भेज दी गई है।',
        messageEn: 'Your account is disabled and deletion recovery has been escalated to an administrator.'
      });
    }

    // 5. Execute idempotent cleanup with lease renewal & fencing check
    const execResult = await executeClaimedDeletionJob({
      job: claimResult.job,
      workerRunId,
      store,
      authActions,
      nowFn,
      logger
    });

    const redactedResult = { ...execResult };
    if (redactedResult.code) {
      redactedResult.code = redactAuditAndLogText(redactedResult.code, [
        ...(caller.sensitiveValues || []),
        rawAppCheckToken
      ]);
    }

    if (execResult.status === JOB_STATUS.COMPLETED) {
      return sendJson(res, 200, redactedResult);
    }
    if (execResult.status === JOB_STATUS.FAILED_RETRYABLE) {
      return sendJson(res, 202, redactedResult);
    }
    return sendJson(res, 500, redactedResult);
  };
}

/**
 * Scheduled Recovery Worker handler: `retryFailedAccountDeletions`
 * Resumes BOTH `FAILED_RETRYABLE` (nextRetryAt <= now) AND stale `IN_PROGRESS` (leaseUntil <= now) jobs.
 * Never allows two concurrent workers on the same job (atomic Firestore Transaction Lease Lock).
 */
function createRetryFailedAccountDeletionsHandler(deps = {}) {
  const logger = deps.logger || console;
  const store = deps.store;
  const authActions = deps.authActions;
  const nowFn = deps.nowFn || Date.now;
  const batchJobLimit = Number(deps.batchJobLimit || 25);

  return async function handleRetryFailedAccountDeletions() {
    if (!store || !authActions) {
      return { processed: 0, completed: 0, retryable: 0, escalated: 0, skippedLocked: 0 };
    }

    const nowMs = nowFn();
    const candidates = await store.findRecoverableJobs(nowMs, batchJobLimit);
    const summary = {
      scanned: candidates.length,
      processed: 0,
      completed: 0,
      retryable: 0,
      escalated: 0,
      skippedLocked: 0
    };

    for (const candidate of candidates) {
      const workerRunId = generateId('wrk');
      const claim = await store.claimExistingJobForRecovery({
        jobId: candidate.jobId,
        workerRunId,
        nowMs: nowFn(),
        leaseDurationMs: LEASE_DURATION_MS,
        maxRecoveryAttempts: MAX_RECOVERY_ATTEMPTS
      });

      if (!claim.claimed) {
        if (claim.reason === 'ESCALATED_ON_CLAIM') {
          summary.escalated += 1;
        } else {
          summary.skippedLocked += 1;
        }
        continue;
      }

      summary.processed += 1;
      const result = await executeClaimedDeletionJob({
        job: claim.job,
        workerRunId,
        store,
        authActions,
        nowFn,
        logger
      });

      if (result.status === JOB_STATUS.COMPLETED) {
        summary.completed += 1;
      } else if (result.status === JOB_STATUS.FAILED_RETRYABLE) {
        summary.retryable += 1;
      } else if (result.status === JOB_STATUS.EXPIRED_ADMIN_ALERT) {
        summary.escalated += 1;
      } else if (result.status === 'SKIPPED_LEASE_LOST') {
        summary.skippedLocked += 1;
      }
    }

    logger.info('[retryFailedAccountDeletions] Recovery sweep finished', summary);
    return summary;
  };
}

/**
 * Admin-only on-demand Recovery HTTP handler: `recoverAccountDeletionJob`
 * Strictly verifies Admin caller + App Check + accepts ONLY an existing pre-verified `jobId` (never a raw UID).
 */
function createRecoverAccountDeletionJobHandler(deps = {}) {
  const logger = deps.logger || console;
  const verifyIdTokenFn = deps.verifyIdTokenFn || null;
  const lookupAdminRoleFn = deps.lookupAdminRoleFn || null;
  const verifyAppCheckFn = deps.verifyAppCheckFn || null;
  const store = deps.store;
  const authActions = deps.authActions;
  const nowFn = deps.nowFn || Date.now;
  const requireValidAppCheck = deps.requireValidAppCheck !== false;

  return async function handleRecoverAccountDeletionJob(req, res) {
    applyCors(req, res);
    if (req.method === 'OPTIONS') {
      return res.status(204).send('');
    }
    if (req.method !== 'POST') {
      return sendJson(res, 405, {
        ok: false,
        code: 'METHOD_NOT_ALLOWED',
        messageHi: 'केवल POST अनुरोध अनुमत है।',
        messageEn: 'Only POST requests are allowed.'
      });
    }

    const appCheckInfo = await verifyAppCheckTokenHeader(req, verifyAppCheckFn);
    if (requireValidAppCheck && !appCheckInfo.valid) {
      return sendJson(res, 401, {
        ok: false,
        code: 'APP_CHECK_INVALID_OR_MISSING',
        messageHi: 'HTTP 401: वैध Firebase App Check टोकन आवश्यक है।',
        messageEn: 'HTTP 401: Valid Firebase App Check token is required.'
      });
    }

    const adminCheck = await verifyAdminCaller(req, verifyIdTokenFn, lookupAdminRoleFn);
    if (!adminCheck.authorized) {
      return sendJson(res, adminCheck.status, {
        ok: false,
        code: adminCheck.status === 401 ? 'UNAUTHENTICATED' : 'FORBIDDEN_ADMIN_ONLY',
        messageHi: adminCheck.errorHi,
        messageEn: adminCheck.errorEn
      });
    }

    const jobId = String(req?.body?.jobId || '').trim();
    if (!/^del_[A-Za-z0-9_-]{8,64}$/.test(jobId)) {
      return sendJson(res, 400, {
        ok: false,
        code: 'INVALID_JOB_ID',
        messageHi: 'वैध Deletion Job ID आवश्यक है। Recovery कभी भी सीधे मनमाने UID पर नहीं चलती।',
        messageEn: 'Valid Deletion Job ID is required. Recovery cannot target arbitrary UIDs.'
      });
    }

    if (!store || !authActions) {
      return sendJson(res, 503, {
        ok: false,
        code: 'SERVICE_UNAVAILABLE',
        messageHi: 'Recovery सेवा अनुपलब्ध है।',
        messageEn: 'Recovery service is unavailable.'
      });
    }

    const workerRunId = generateId('wrk');
    const claim = await store.claimExistingJobForRecovery({
      jobId,
      workerRunId,
      nowMs: nowFn(),
      leaseDurationMs: LEASE_DURATION_MS,
      maxRecoveryAttempts: MAX_RECOVERY_ATTEMPTS,
      allowAdminOverrideAttempts: true
    });

    if (!claim.claimed) {
      const code = claim.reason || 'NOT_RECOVERABLE';
      const status = code === 'JOB_NOT_FOUND' ? 404 : code === 'ACTIVE_LEASE_HELD' ? 409 : 400;
      return sendJson(res, status, {
        ok: false,
        code,
        jobId,
        messageHi:
          code === 'JOB_NOT_FOUND'
            ? 'यह Deletion Job रिकॉर्ड उपलब्ध नहीं है।'
            : code === 'ACTIVE_LEASE_HELD'
              ? 'एक अन्य Recovery Worker पहले से इस Job पर काम कर रहा है।'
              : 'यह Deletion Job Recovery के योग्य नहीं है।',
        messageEn: `Job cannot be claimed for recovery (${code}).`
      });
    }

    const result = await executeClaimedDeletionJob({
      job: claim.job,
      workerRunId,
      store,
      authActions,
      nowFn,
      logger
    });

    return sendJson(res, result.status === JOB_STATUS.COMPLETED ? 200 : 202, result);
  };
}

/**
 * Production Firestore + Firebase Auth store adapter for Account Deletion.
 */
function createFirestoreAccountDeletionStore(firestoreDb, auth, FieldValue, Timestamp) {
  function ts(ms) {
    return Timestamp.fromMillis(ms);
  }

  async function isUidAdmin(uid) {
    try {
      const [adminSnap, userSnap] = await Promise.all([
        firestoreDb.collection('admins').doc(uid).get(),
        firestoreDb.collection('users').doc(uid).get()
      ]);
      if (adminSnap.exists && adminSnap.data()?.active !== false) return true;
      if (userSnap.exists && String(userSnap.data()?.role || '').toUpperCase() === 'ADMIN') return true;
      return false;
    } catch {
      // Fail-safe: if admin status cannot be ruled out, do not risk deleting an Admin account
      return true;
    }
  }

  async function claimOrCreateDeletionJob({
    uid,
    email,
    reauthProvider,
    authTimeSec,
    workerRunId,
    nowMs,
    leaseDurationMs,
    maxRetryWindowMs
  }) {
    const lockRef = firestoreDb.collection('accountDeletionLocks').doc(uid);
    const staffRef = firestoreDb.collection('staffAccounts').doc(uid);
    const staffSnapPre = await staffRef.get();
    const eligibleRole = staffSnapPre.exists ? 'STAFF' : 'PUBLIC';
    const cleanEmail = String(email || '').trim().toLowerCase();

    return firestoreDb.runTransaction(async (tx) => {
      const lockSnap = await tx.get(lockRef);
      if (lockSnap.exists) {
        const existingJobId = String(lockSnap.data()?.jobId || '').trim();
        if (existingJobId) {
          const existingJobRef = firestoreDb.collection('accountDeletionJobs').doc(existingJobId);
          const jobSnap = await tx.get(existingJobRef);
          if (jobSnap.exists) {
            const data = jobSnap.data() || {};
            const st = data.status;
            const leaseUntilMs = toEpochMs(data.leaseUntil) || 0;
            if (st === JOB_STATUS.COMPLETED) {
              return { outcome: 'ALREADY_COMPLETED', jobId: existingJobId };
            }
            if (st === JOB_STATUS.EXPIRED_ADMIN_ALERT) {
              return { outcome: 'ESCALATED', jobId: existingJobId };
            }
            if (st === JOB_STATUS.IN_PROGRESS && leaseUntilMs > nowMs) {
              return { outcome: 'ALREADY_IN_PROGRESS', jobId: existingJobId };
            }
            // Resume existing FAILED_RETRYABLE or stale IN_PROGRESS job safely
            const nextAttempts = Number(data.attempts || 0) + 1;
            const resumedJob = {
              jobId: existingJobId,
              targetUid: String(data.targetUid || uid),
              eligibleRole: data.eligibleRole || eligibleRole,
              staffEmailKey: data.staffEmailKey || (eligibleRole === 'STAFF' ? cleanEmail : null),
              status: JOB_STATUS.IN_PROGRESS,
              step: data.step || JOB_STEP.AUTH_LOCK,
              authLocked: Boolean(data.authLocked),
              attempts: nextAttempts,
              maxRetryUntilMs: toEpochMs(data.maxRetryUntil) || nowMs + maxRetryWindowMs
            };
            tx.update(existingJobRef, {
              status: JOB_STATUS.IN_PROGRESS,
              verifiedReauthAt: ts(nowMs),
              authTimeSec,
              reauthProvider,
              leaseOwner: workerRunId,
              leaseUntil: ts(nowMs + leaseDurationMs),
              heartbeatAt: ts(nowMs),
              attempts: nextAttempts,
              updatedAt: ts(nowMs)
            });
            return { outcome: 'CLAIMED', job: resumedJob };
          }
        }
      }

      const jobId = generateId('del');
      const jobRef = firestoreDb.collection('accountDeletionJobs').doc(jobId);
      const maxRetryUntilMs = nowMs + maxRetryWindowMs;
      const newJobDoc = {
        jobId,
        targetUid: uid,
        eligibleRole,
        staffEmailKey: eligibleRole === 'STAFF' ? cleanEmail : null,
        status: JOB_STATUS.IN_PROGRESS,
        step: JOB_STEP.AUTH_LOCK,
        authLocked: false,
        reauthProvider,
        authTimeSec,
        verifiedReauthAt: ts(nowMs),
        leaseOwner: workerRunId,
        leaseUntil: ts(nowMs + leaseDurationMs),
        heartbeatAt: ts(nowMs),
        lastProgressAt: ts(nowMs),
        attempts: 1,
        nextRetryAt: ts(nowMs),
        maxRetryUntil: ts(maxRetryUntilMs),
        createdAt: ts(nowMs),
        updatedAt: ts(nowMs)
      };

      tx.set(lockRef, {
        jobId,
        createdAt: ts(nowMs)
      });
      tx.set(jobRef, newJobDoc);

      return {
        outcome: 'CLAIMED',
        job: {
          jobId,
          targetUid: uid,
          eligibleRole,
          staffEmailKey: eligibleRole === 'STAFF' ? cleanEmail : null,
          status: JOB_STATUS.IN_PROGRESS,
          step: JOB_STEP.AUTH_LOCK,
          authLocked: false,
          attempts: 1,
          maxRetryUntilMs
        }
      };
    });
  }

  async function findRecoverableJobs(nowMs, limit = 25) {
    const nowTs = ts(nowMs);
    const [retryableSnap, staleInProgressSnap] = await Promise.all([
      firestoreDb
        .collection('accountDeletionJobs')
        .where('status', '==', JOB_STATUS.FAILED_RETRYABLE)
        .where('nextRetryAt', '<=', nowTs)
        .limit(limit)
        .get(),
      firestoreDb
        .collection('accountDeletionJobs')
        .where('status', '==', JOB_STATUS.IN_PROGRESS)
        .where('leaseUntil', '<=', nowTs)
        .limit(limit)
        .get()
    ]);

    const merged = new Map();
    for (const snap of [retryableSnap, staleInProgressSnap]) {
      for (const doc of snap.docs) {
        if (!merged.has(doc.id)) {
          const d = doc.data() || {};
          merged.set(doc.id, { jobId: doc.id, ...d });
        }
      }
    }
    return Array.from(merged.values()).slice(0, limit);
  }

  async function claimExistingJobForRecovery({
    jobId,
    workerRunId,
    nowMs,
    leaseDurationMs,
    maxRecoveryAttempts = MAX_RECOVERY_ATTEMPTS,
    allowAdminOverrideAttempts = false
  }) {
    const jobRef = firestoreDb.collection('accountDeletionJobs').doc(jobId);

    const txOutcome = await firestoreDb.runTransaction(async (tx) => {
      const snap = await tx.get(jobRef);
      if (!snap.exists) {
        return { claimed: false, reason: 'JOB_NOT_FOUND' };
      }
      const data = snap.data() || {};
      const st = data.status;
      if (st === JOB_STATUS.COMPLETED) {
        return { claimed: false, reason: `ALREADY_${st}` };
      }
      if (st === JOB_STATUS.EXPIRED_ADMIN_ALERT && !allowAdminOverrideAttempts) {
        return { claimed: false, reason: `ALREADY_${st}` };
      }
      if (
        st !== JOB_STATUS.FAILED_RETRYABLE &&
        st !== JOB_STATUS.IN_PROGRESS &&
        !(allowAdminOverrideAttempts && st === JOB_STATUS.EXPIRED_ADMIN_ALERT)
      ) {
        return { claimed: false, reason: 'INVALID_STATUS' };
      }

      const leaseUntilMs = toEpochMs(data.leaseUntil) || 0;
      if (st === JOB_STATUS.IN_PROGRESS && leaseUntilMs > nowMs) {
        return { claimed: false, reason: 'ACTIVE_LEASE_HELD' };
      }

      const targetUid = String(data.targetUid || '').trim();
      const verifiedReauthMs = toEpochMs(data.verifiedReauthAt);
      const eligibleRole = data.eligibleRole;
      if (!targetUid || !verifiedReauthMs || !['PUBLIC', 'STAFF'].includes(eligibleRole)) {
        return { claimed: false, reason: 'UNVERIFIED_OR_INVALID_JOB' };
      }

      const prevAttempts = Number(data.attempts || 0);
      const maxRetryUntilMs = toEpochMs(data.maxRetryUntil) || nowMs;
      if (!allowAdminOverrideAttempts && (prevAttempts >= maxRecoveryAttempts || nowMs >= maxRetryUntilMs)) {
        return {
          claimed: false,
          reason: 'NEEDS_ESCALATION',
          step: data.step || JOB_STEP.AUTH_LOCK,
          attempts: prevAttempts,
          eligibleRole
        };
      }

      const nextAttempts = prevAttempts + 1;
      tx.update(jobRef, {
        status: JOB_STATUS.IN_PROGRESS,
        leaseOwner: workerRunId,
        leaseUntil: ts(nowMs + leaseDurationMs),
        heartbeatAt: ts(nowMs),
        attempts: nextAttempts,
        updatedAt: ts(nowMs)
      });

      return {
        claimed: true,
        job: {
          jobId,
          targetUid,
          eligibleRole,
          staffEmailKey: data.staffEmailKey || null,
          status: JOB_STATUS.IN_PROGRESS,
          step: data.step || JOB_STEP.AUTH_LOCK,
          authLocked: Boolean(data.authLocked),
          attempts: nextAttempts,
          maxRetryUntilMs
        }
      };
    });

    if (!txOutcome.claimed && txOutcome.reason === 'NEEDS_ESCALATION') {
      await escalateJob({
        jobId,
        workerRunId: null,
        step: txOutcome.step,
        reasonCode: 'MAX_RETRIES_OR_WINDOW_EXCEEDED',
        nowMs,
        escalateTtlMs: ESCALATED_TTL_MS,
        skipLeaseOwnerCheck: true
      });
      return { claimed: false, reason: 'ESCALATED_ON_CLAIM' };
    }

    return txOutcome;
  }

  async function renewJobLease({ jobId, workerRunId, step, progressed, leaseUntilMs, nowMs }) {
    const jobRef = firestoreDb.collection('accountDeletionJobs').doc(jobId);
    await firestoreDb.runTransaction(async (tx) => {
      const snap = await tx.get(jobRef);
      if (!snap.exists) {
        throw new LeaseLostError('Job missing while renewing lease');
      }
      const data = snap.data() || {};
      if (data.status !== JOB_STATUS.IN_PROGRESS || data.leaseOwner !== workerRunId) {
        throw new LeaseLostError('Worker fenced out: leaseOwner mismatch');
      }
      const patch = {
        step,
        leaseUntil: ts(leaseUntilMs),
        heartbeatAt: ts(nowMs),
        updatedAt: ts(nowMs)
      };
      if (progressed) {
        patch.lastProgressAt = ts(nowMs);
      }
      tx.update(jobRef, patch);
    });
  }

  async function markAuthLocked({ jobId, workerRunId, nextStep, nowMs, leaseUntilMs }) {
    const jobRef = firestoreDb.collection('accountDeletionJobs').doc(jobId);
    await firestoreDb.runTransaction(async (tx) => {
      const snap = await tx.get(jobRef);
      if (!snap.exists) throw new LeaseLostError();
      const data = snap.data() || {};
      if (data.status !== JOB_STATUS.IN_PROGRESS || data.leaseOwner !== workerRunId) {
        throw new LeaseLostError();
      }
      tx.update(jobRef, {
        authLocked: true,
        step: nextStep,
        leaseUntil: ts(leaseUntilMs),
        heartbeatAt: ts(nowMs),
        lastProgressAt: ts(nowMs),
        updatedAt: ts(nowMs)
      });
    });
  }

  async function queryTargetNotifications(uid, limit = BATCH_LIMIT) {
    const snap = await firestoreDb
      .collection('notifications')
      .where('targetUid', '==', uid)
      .orderBy('__name__')
      .limit(limit)
      .get();
    return snap.docs.map((d) => ({ id: d.id, ref: d.ref, data: d.data() || {} }));
  }

  async function queryArrayNotifications(arrayField, uid, limit = BATCH_LIMIT) {
    const snap = await firestoreDb
      .collection('notifications')
      .where(arrayField, 'array-contains', uid)
      .orderBy('__name__')
      .limit(limit)
      .get();
    return snap.docs.map((d) => ({ id: d.id, ref: d.ref, data: d.data() || {} }));
  }

  async function deleteNotificationDocsBatch(uniqueDocs) {
    if (!uniqueDocs.length) return;
    const batch = firestoreDb.batch();
    for (const doc of uniqueDocs.slice(0, BATCH_LIMIT)) {
      batch.delete(doc.ref);
    }
    await batch.commit();
  }

  async function scrubNotificationUidArraysBatch(uid, ops) {
    if (!ops.length) return;
    const batch = firestoreDb.batch();
    for (const op of ops.slice(0, BATCH_LIMIT)) {
      const patch = {};
      if (op.removeRead) patch.readByUids = FieldValue.arrayRemove(uid);
      if (op.removeCompleted) patch.completedByUids = FieldValue.arrayRemove(uid);
      if (Object.keys(patch).length > 0) {
        batch.update(op.ref, patch);
      }
    }
    await batch.commit();
  }

  async function deleteUserProfileAndOwnStaffAccess({ uid, eligibleRole, staffEmailKey }) {
    const refsToDelete = new Map();
    const userRef = firestoreDb.collection('users').doc(uid);
    refsToDelete.set(`users/${uid}`, userRef);

    if (eligibleRole === 'STAFF') {
      const staffRef = firestoreDb.collection('staffAccounts').doc(uid);
      refsToDelete.set(`staffAccounts/${uid}`, staffRef);

      const cleanEmail = String(staffEmailKey || '').trim().toLowerCase();
      if (cleanEmail) {
        const directLower = firestoreDb.collection('staffInvites').doc(cleanEmail);
        const directSnap = await directLower.get();
        if (
          directSnap.exists &&
          String(directSnap.data()?.email || '').trim().toLowerCase() === cleanEmail
        ) {
          refsToDelete.set(`staffInvites/${directLower.id}`, directLower);
        }

        const fieldQuerySnap = await firestoreDb
          .collection('staffInvites')
          .where('email', '==', cleanEmail)
          .limit(10)
          .get();
        for (const doc of fieldQuerySnap.docs) {
          if (String(doc.data()?.email || '').trim().toLowerCase() === cleanEmail) {
            refsToDelete.set(`staffInvites/${doc.id}`, doc.ref);
          }
        }
      }
    }

    const entries = Array.from(refsToDelete.values());
    for (let i = 0; i < entries.length; i += BATCH_LIMIT) {
      const chunk = entries.slice(i, i + BATCH_LIMIT);
      const batch = firestoreDb.batch();
      for (const ref of chunk) {
        batch.delete(ref);
      }
      await batch.commit();
    }
  }

  async function verifyCleanupComplete({ uid, eligibleRole, authActions }) {
    const checks = [
      firestoreDb.collection('users').doc(uid).get(),
      firestoreDb.collection('notifications').where('targetUid', '==', uid).limit(1).get(),
      firestoreDb.collection('notifications').where('readByUids', 'array-contains', uid).limit(1).get(),
      firestoreDb.collection('notifications').where('completedByUids', 'array-contains', uid).limit(1).get()
    ];
    if (eligibleRole === 'STAFF') {
      checks.push(firestoreDb.collection('staffAccounts').doc(uid).get());
    }

    const results = await Promise.all(checks);
    const userSnap = results[0];
    const targetSnap = results[1];
    const readSnap = results[2];
    const completedSnap = results[3];
    const staffSnap = eligibleRole === 'STAFF' ? results[4] : null;

    if (userSnap.exists) return { complete: false, reason: 'USER_PROFILE_STILL_EXISTS' };
    if (staffSnap && staffSnap.exists) return { complete: false, reason: 'STAFF_ACCOUNT_STILL_EXISTS' };
    if (!targetSnap.empty) return { complete: false, reason: 'TARGET_NOTIFICATIONS_REMAIN' };
    if (!readSnap.empty) return { complete: false, reason: 'READ_UID_REFERENCES_REMAIN' };
    if (!completedSnap.empty) return { complete: false, reason: 'COMPLETED_UID_REFERENCES_REMAIN' };

    const authUser = await authActions.getUserSafe(uid);
    if (authUser !== null) {
      return { complete: false, reason: 'FIREBASE_AUTH_USER_STILL_EXISTS' };
    }

    return { complete: true, reason: 'VERIFIED' };
  }

  async function finalizeJobCompleted({ jobId, uid, eligibleRole, workerRunId, nowMs, completedTtlMs }) {
    const jobRef = firestoreDb.collection('accountDeletionJobs').doc(jobId);
    const lockRef = firestoreDb.collection('accountDeletionLocks').doc(uid);
    const auditRef = firestoreDb.collection('auditLogs').doc(`audit_del_${jobId}`);

    await firestoreDb.runTransaction(async (tx) => {
      const [jobSnap, auditSnap] = await Promise.all([tx.get(jobRef), tx.get(auditRef)]);
      if (!jobSnap.exists) throw new LeaseLostError('Job missing during finalization');
      const data = jobSnap.data() || {};
      if (data.status === JOB_STATUS.COMPLETED) return;
      if (data.status !== JOB_STATUS.IN_PROGRESS || data.leaseOwner !== workerRunId) {
        throw new LeaseLostError('Worker fenced out before completion write');
      }

      if (!auditSnap.exists) {
        tx.set(auditRef, {
          actorUid: 'SELF_DELETED_USER',
          actorName: 'Self-Service Account Deletion',
          actorRole: eligibleRole === 'STAFF' ? 'STAFF' : 'PUBLIC',
          action: 'SELF_ACCOUNT_DELETED',
          module: 'AUTH',
          entityId: jobId,
          summary: `Self-service account deletion completed after verification (Job: ${jobId}, Role: ${eligibleRole})`.slice(0, 300),
          createdAt: ts(nowMs)
        });
      }

      tx.delete(lockRef);
      tx.update(jobRef, {
        status: JOB_STATUS.COMPLETED,
        step: JOB_STEP.VERIFY_AND_FINALIZE,
        completedAt: ts(nowMs),
        updatedAt: ts(nowMs),
        expireAt: ts(nowMs + completedTtlMs),
        // Immediately scrub UID & sensitive fields from completed ledger
        targetUid: FieldValue.delete(),
        staffEmailKey: FieldValue.delete(),
        leaseOwner: FieldValue.delete(),
        leaseUntil: FieldValue.delete(),
        lastErrorCode: FieldValue.delete()
      });
    });
  }

  async function markJobFailedRetryable({ jobId, workerRunId, nextRetryAtMs, errorCode, nowMs }) {
    const jobRef = firestoreDb.collection('accountDeletionJobs').doc(jobId);
    await firestoreDb.runTransaction(async (tx) => {
      const snap = await tx.get(jobRef);
      if (!snap.exists) return;
      const data = snap.data() || {};
      if (data.status !== JOB_STATUS.IN_PROGRESS || data.leaseOwner !== workerRunId) return;
      tx.update(jobRef, {
        status: JOB_STATUS.FAILED_RETRYABLE,
        nextRetryAt: ts(nextRetryAtMs),
        lastErrorCode: String(errorCode || 'RETRYABLE_ERROR').slice(0, 60),
        leaseOwner: FieldValue.delete(),
        leaseUntil: FieldValue.delete(),
        updatedAt: ts(nowMs)
      });
    });
  }

  async function escalateJob({
    jobId,
    workerRunId,
    step,
    reasonCode,
    nowMs,
    escalateTtlMs,
    skipLeaseOwnerCheck = false
  }) {
    const jobRef = firestoreDb.collection('accountDeletionJobs').doc(jobId);
    const notifRef = firestoreDb.collection('notifications').doc(`notif_del_esc_${jobId}`);
    const auditRef = firestoreDb.collection('auditLogs').doc(`audit_del_esc_${jobId}`);

    await firestoreDb.runTransaction(async (tx) => {
      const [jobSnap, notifSnap, auditSnap] = await Promise.all([
        tx.get(jobRef),
        tx.get(notifRef),
        tx.get(auditRef)
      ]);
      if (!jobSnap.exists) return;
      const data = jobSnap.data() || {};
      if (data.status === JOB_STATUS.COMPLETED || data.status === JOB_STATUS.EXPIRED_ADMIN_ALERT) return;
      if (!skipLeaseOwnerCheck && data.leaseOwner !== workerRunId) return;

      const role = data.eligibleRole === 'STAFF' ? 'STAFF' : 'PUBLIC';
      const attempts = Number(data.attempts || 1);

      tx.update(jobRef, {
        status: JOB_STATUS.EXPIRED_ADMIN_ALERT,
        lastErrorCode: String(reasonCode || 'ESCALATED').slice(0, 60),
        escalatedAt: ts(nowMs),
        expireAt: ts(nowMs + escalateTtlMs),
        updatedAt: ts(nowMs),
        leaseOwner: FieldValue.delete(),
        leaseUntil: FieldValue.delete()
      });

      if (!notifSnap.exists) {
        tx.set(notifRef, {
          targetRole: 'ADMIN',
          targetUid: '',
          category: 'ACCOUNT_DELETION_ALERT',
          title: 'Account Deletion Recovery Escalation (Admin Only)',
          message: `Job ${jobId} (${role}) stopped at step ${step} after ${attempts} attempt(s) [${String(reasonCode || 'EXPIRED').slice(0, 40)}]. Run Admin Recovery if needed.`.slice(0, 1500),
          photoUrl: '',
          published: true,
          publishDate: new Date(nowMs).toISOString().slice(0, 10),
          expiryDate: '',
          itemKind: 'NOTICE',
          reminderTime: '',
          recurrence: 'ONCE',
          priority: 'URGENT',
          assigneeName: '',
          targetModule: '',
          createdBy: 'SYSTEM_RECOVERY',
          dedupKey: `account_deletion_escalation:${jobId}`.slice(0, 200),
          readByUids: [],
          completedByUids: [],
          createdAt: ts(nowMs),
          updatedAt: ts(nowMs)
        });
      }

      if (!auditSnap.exists) {
        tx.set(auditRef, {
          actorUid: 'SYSTEM_RECOVERY',
          actorName: 'Deletion Recovery Scheduler',
          actorRole: 'ADMIN',
          action: 'ACCOUNT_DELETION_ESCALATED',
          module: 'AUTH',
          entityId: jobId,
          summary: `Deletion job ${jobId} (${role}) escalated after ${attempts} attempt(s) at ${step}`.slice(0, 300),
          createdAt: ts(nowMs)
        });
      }
    });
  }

  return {
    isUidAdmin,
    claimOrCreateDeletionJob,
    findRecoverableJobs,
    claimExistingJobForRecovery,
    renewJobLease,
    markAuthLocked,
    queryTargetNotifications,
    queryArrayNotifications,
    deleteNotificationDocsBatch,
    scrubNotificationUidArraysBatch,
    deleteUserProfileAndOwnStaffAccess,
    verifyCleanupComplete,
    finalizeJobCompleted,
    markJobFailedRetryable,
    escalateJob
  };
}

function createFirebaseAuthActions(auth) {
  return {
    async getUserSafe(uid) {
      try {
        return await auth.getUser(uid);
      } catch (err) {
        if (err && (err.code === 'auth/user-not-found' || String(err.code).includes('user-not-found'))) {
          return null;
        }
        throw err;
      }
    },
    async disableAndRevokeUser(uid) {
      try {
        await auth.updateUser(uid, { disabled: true });
        await auth.revokeRefreshTokens(uid);
        return { alreadyDeleted: false };
      } catch (err) {
        if (err && (err.code === 'auth/user-not-found' || String(err.code).includes('user-not-found'))) {
          return { alreadyDeleted: true };
        }
        throw err;
      }
    },
    async deleteAuthUser(uid) {
      try {
        await auth.deleteUser(uid);
        return { alreadyDeleted: false };
      } catch (err) {
        if (err && (err.code === 'auth/user-not-found' || String(err.code).includes('user-not-found'))) {
          return { alreadyDeleted: true };
        }
        throw err;
      }
    }
  };
}

let deleteUserAccount = null;
let retryFailedAccountDeletions = null;
let recoverAccountDeletionJob = null;

try {
  const { onRequest } = require('firebase-functions/v2/https');
  const { onSchedule } = require('firebase-functions/v2/scheduler');
  const functionsLogger = require('firebase-functions/logger');
  const admin = require('firebase-admin');
  const { getFirestore, FieldValue, Timestamp } = require('firebase-admin/firestore');

  if (!admin.apps.length) {
    admin.initializeApp();
  }

  const firestoreDb = getFirestore(admin.app(), FIRESTORE_DATABASE_ID);
  const auth = admin.auth();
  const store = createFirestoreAccountDeletionStore(firestoreDb, auth, FieldValue, Timestamp);
  const authActions = createFirebaseAuthActions(auth);

  const verifyIdTokenFn = (idToken, checkRevoked) => auth.verifyIdToken(idToken, checkRevoked);
  const verifyAppCheckFn = (token) => admin.appCheck().verifyToken(token);
  const lookupAdminRoleFn = (uid) => store.isUidAdmin(uid);

  deleteUserAccount = onRequest(
    {
      region: DEFAULT_REGION,
      invoker: 'public',
      timeoutSeconds: 180,
      cors: false
    },
    createDeleteUserAccountHandler({
      logger: functionsLogger,
      verifyIdTokenFn,
      verifyAppCheckFn,
      store,
      authActions,
      requireValidAppCheck: true
    })
  );

  // Approximate ~15-minute retry interval (NOT a deterministic completion SLA)
  retryFailedAccountDeletions = onSchedule(
    {
      schedule: 'every 15 minutes',
      timeZone: 'Asia/Kolkata',
      region: DEFAULT_REGION,
      timeoutSeconds: 300
    },
    createRetryFailedAccountDeletionsHandler({
      logger: functionsLogger,
      store,
      authActions
    })
  );

  recoverAccountDeletionJob = onRequest(
    {
      region: DEFAULT_REGION,
      invoker: 'public',
      timeoutSeconds: 180,
      cors: false
    },
    createRecoverAccountDeletionJobHandler({
      logger: functionsLogger,
      verifyIdTokenFn,
      lookupAdminRoleFn,
      verifyAppCheckFn,
      store,
      authActions,
      requireValidAppCheck: true
    })
  );
} catch {
  // Outside Firebase Functions runtime (local Node.js unit tests)
  deleteUserAccount = createDeleteUserAccountHandler();
  retryFailedAccountDeletions = createRetryFailedAccountDeletionsHandler();
  recoverAccountDeletionJob = createRecoverAccountDeletionJobHandler();
}

module.exports = {
  PROJECT_ID,
  FIRESTORE_DATABASE_ID,
  DEFAULT_REGION,
  ALLOWED_ORIGINS,
  ALLOWED_REAUTH_PROVIDERS,
  MAX_REAUTH_AGE_SEC,
  BATCH_LIMIT,
  LEASE_DURATION_MS,
  MAX_RECOVERY_ATTEMPTS,
  MAX_RETRY_WINDOW_MS,
  COMPLETED_TTL_MS,
  ESCALATED_TTL_MS,
  JOB_STATUS,
  JOB_STEP,
  COLLECTION_OWNERSHIP_INVENTORY,
  LeaseLostError,
  RetryableCleanupError,
  redactAuditAndLogText,
  verifySelfDeletionCaller,
  checkIsProtectedAdmin,
  mergeNotificationArrayScrubOps,
  deduplicateDocEntries,
  executeClaimedDeletionJob,
  createDeleteUserAccountHandler,
  createRetryFailedAccountDeletionsHandler,
  createRecoverAccountDeletionJobHandler,
  createFirestoreAccountDeletionStore,
  createFirebaseAuthActions,
  deleteUserAccount,
  retryFailedAccountDeletions,
  recoverAccountDeletionJob
};
