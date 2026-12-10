'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const {
  ALLOWED_ORIGINS,
  BATCH_LIMIT,
  LEASE_DURATION_MS,
  MAX_RECOVERY_ATTEMPTS,
  MAX_RETRY_WINDOW_MS,
  JOB_STATUS,
  JOB_STEP,
  COLLECTION_OWNERSHIP_INVENTORY,
  LeaseLostError,
  createDeleteUserAccountHandler,
  createRetryFailedAccountDeletionsHandler,
  createRecoverAccountDeletionJobHandler
} = require('./account-deletion.js');
const functionsIndex = require('./index.js');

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

function createLogSpy() {
  const entries = [];
  const push = (level, msg, meta) => entries.push({ level, msg, meta: meta ? JSON.stringify(meta) : '' });
  return {
    entries,
    info: (m, meta) => push('info', m, meta),
    warn: (m, meta) => push('warn', m, meta),
    error: (m, meta) => push('error', m, meta)
  };
}

/**
 * Rich in-memory stateful simulator for Phase 1 deletion store + Firebase Auth + Goshala protected collections.
 */
function createInMemoryDeletionEnv(initialNowMs = 1_760_000_000_000) {
  let clockMs = initialNowMs;
  const users = new Map();
  const admins = new Map();
  const staffAccounts = new Map();
  const staffInvites = new Map();
  const notifications = new Map();
  const jobs = new Map();
  const locks = new Map();
  const auditLogs = new Map();

  // Protected Goshala & Financial collections (MUST NEVER change or delete)
  const cattle = new Map([['cow_1', { animalCode: 'JBGS-G-001', name: 'गौरी', publicApproved: true }]]);
  const cattlePhotos = new Map([['cow_1', { cattleId: 'cow_1', imageBase64: 'abc...' }]]);
  const publicCattleCards = new Map([['JBGS-G-001', { animalCode: 'JBGS-G-001', publicApproved: true }]]);
  const donations = new Map([['don_1', { donorUid: 'pub_1', donorName: 'राम', donorPhone: '9876543210', amountInr: 1100, paymentStatus: 'VERIFIED_SUCCESS' }]]);
  const donationReceipts = new Map([['don_1', { receiptNumber: 'JBGS-RCPT-1', donorUid: 'pub_1', amountInr: 1100 }]]);
  const paymentOrders = new Map([['ord_1', { donorUid: 'pub_1', amountInr: 1100, status: 'PAID' }]]);
  const paymentTransactions = new Map([['tx_1', { payerUid: 'pub_1', amountInr: 1100, status: 'SUCCESS' }]]);
  const financialTransactions = new Map([['ftx_1', { txType: 'INCOME', amountInr: 1100, recordedBy: 'staff_a' }]]);
  const healthRecords = new Map([['hr_1', { cattleId: 'cow_1', recordedBy: 'staff_a' }]]);
  const sponsorships = new Map([['sp_1', { applicantUid: 'pub_1', cattleId: 'cow_1', totalSupportInr: 3000 }]]);
  const productOrders = new Map([['po_1', { buyerUid: 'pub_1', totalAmountInr: 500 }]]);
  const staffOperations = new Map([['so_1', { staffUid: 'staff_a', entryType: 'SALARY', amountInr: 12000 }]]);

  // Firebase Auth simulation
  const authUsers = new Map();
  let jobSeq = 1;
  let maxBatchSizeSeen = 0;
  let failOnBatchCommitCall = -1;
  let batchCommitCalls = 0;
  let forceVerificationIncomplete = false;
  let renewCallHook = null;

  const authActions = {
    async getUserSafe(uid) {
      return authUsers.has(uid) ? { ...authUsers.get(uid) } : null;
    },
    async disableAndRevokeUser(uid) {
      if (!authUsers.has(uid)) return { alreadyDeleted: true };
      const u = authUsers.get(uid);
      u.disabled = true;
      u.tokensRevokedAt = clockMs;
      return { alreadyDeleted: false };
    },
    async deleteAuthUser(uid) {
      if (!authUsers.has(uid)) return { alreadyDeleted: true };
      authUsers.delete(uid);
      return { alreadyDeleted: false };
    }
  };

  const store = {
    async isUidAdmin(uid) {
      const a = admins.get(uid);
      if (a && a.active !== false) return true;
      const u = users.get(uid);
      if (u && String(u.role || '').toUpperCase() === 'ADMIN') return true;
      return false;
    },

    async claimOrCreateDeletionJob({
      uid,
      email,
      reauthProvider,
      authTimeSec,
      workerRunId,
      nowMs,
      leaseDurationMs,
      maxRetryWindowMs
    }) {
      const existingLock = locks.get(uid);
      const eligibleRole = staffAccounts.has(uid) ? 'STAFF' : 'PUBLIC';
      const cleanEmail = String(email || '').trim().toLowerCase();

      if (existingLock && existingLock.jobId && jobs.has(existingLock.jobId)) {
        const job = jobs.get(existingLock.jobId);
        if (job.status === JOB_STATUS.COMPLETED) {
          return { outcome: 'ALREADY_COMPLETED', jobId: job.jobId };
        }
        if (job.status === JOB_STATUS.EXPIRED_ADMIN_ALERT) {
          return { outcome: 'ESCALATED', jobId: job.jobId };
        }
        if (job.status === JOB_STATUS.IN_PROGRESS && (job.leaseUntilMs || 0) > nowMs) {
          return { outcome: 'ALREADY_IN_PROGRESS', jobId: job.jobId };
        }
        job.status = JOB_STATUS.IN_PROGRESS;
        job.leaseOwner = workerRunId;
        job.leaseUntilMs = nowMs + leaseDurationMs;
        job.heartbeatAtMs = nowMs;
        job.verifiedReauthAtMs = nowMs;
        job.attempts = Number(job.attempts || 0) + 1;
        return { outcome: 'CLAIMED', job: { ...job } };
      }

      const jobId = `del_job_${jobSeq++}_${Math.random().toString(36).slice(2, 8)}`;
      const newJob = {
        jobId,
        targetUid: uid,
        eligibleRole,
        staffEmailKey: eligibleRole === 'STAFF' ? cleanEmail : null,
        status: JOB_STATUS.IN_PROGRESS,
        step: JOB_STEP.AUTH_LOCK,
        authLocked: false,
        reauthProvider,
        authTimeSec,
        verifiedReauthAtMs: nowMs,
        leaseOwner: workerRunId,
        leaseUntilMs: nowMs + leaseDurationMs,
        heartbeatAtMs: nowMs,
        lastProgressAtMs: nowMs,
        attempts: 1,
        nextRetryAtMs: nowMs,
        maxRetryUntilMs: nowMs + maxRetryWindowMs
      };
      locks.set(uid, { jobId, createdAtMs: nowMs });
      jobs.set(jobId, newJob);
      return { outcome: 'CLAIMED', job: { ...newJob } };
    },

    async findRecoverableJobs(nowMs, limit = 25) {
      const out = [];
      for (const job of jobs.values()) {
        if (job.status === JOB_STATUS.FAILED_RETRYABLE && (job.nextRetryAtMs || 0) <= nowMs) {
          out.push({ ...job });
        } else if (job.status === JOB_STATUS.IN_PROGRESS && (job.leaseUntilMs || 0) <= nowMs) {
          out.push({ ...job });
        }
        if (out.length >= limit) break;
      }
      return out;
    },

    async claimExistingJobForRecovery({
      jobId,
      workerRunId,
      nowMs,
      leaseDurationMs,
      maxRecoveryAttempts = MAX_RECOVERY_ATTEMPTS,
      allowAdminOverrideAttempts = false
    }) {
      const job = jobs.get(jobId);
      if (!job) return { claimed: false, reason: 'JOB_NOT_FOUND' };
      if (job.status === JOB_STATUS.COMPLETED) return { claimed: false, reason: 'ALREADY_COMPLETED' };
      if (job.status === JOB_STATUS.EXPIRED_ADMIN_ALERT && !allowAdminOverrideAttempts) {
        return { claimed: false, reason: 'ALREADY_EXPIRED_ADMIN_ALERT' };
      }
      if (job.status === JOB_STATUS.IN_PROGRESS && (job.leaseUntilMs || 0) > nowMs) {
        return { claimed: false, reason: 'ACTIVE_LEASE_HELD' };
      }
      if (!job.targetUid || !job.verifiedReauthAtMs || !['PUBLIC', 'STAFF'].includes(job.eligibleRole)) {
        return { claimed: false, reason: 'UNVERIFIED_OR_INVALID_JOB' };
      }
      const prevAttempts = Number(job.attempts || 0);
      if (!allowAdminOverrideAttempts && (prevAttempts >= maxRecoveryAttempts || nowMs >= job.maxRetryUntilMs)) {
        await store.escalateJob({
          jobId,
          workerRunId: null,
          step: job.step,
          reasonCode: 'MAX_RETRIES_OR_WINDOW_EXCEEDED',
          nowMs,
          escalateTtlMs: 30 * 86400_000,
          skipLeaseOwnerCheck: true
        });
        return { claimed: false, reason: 'ESCALATED_ON_CLAIM' };
      }
      job.status = JOB_STATUS.IN_PROGRESS;
      job.leaseOwner = workerRunId;
      job.leaseUntilMs = nowMs + leaseDurationMs;
      job.heartbeatAtMs = nowMs;
      job.attempts = prevAttempts + 1;
      return { claimed: true, job: { ...job } };
    },

    async renewJobLease({ jobId, workerRunId, step, progressed, leaseUntilMs, nowMs }) {
      if (typeof renewCallHook === 'function') {
        await renewCallHook({ jobId, workerRunId, step, progressed, jobs });
      }
      const job = jobs.get(jobId);
      if (!job || job.status !== JOB_STATUS.IN_PROGRESS || job.leaseOwner !== workerRunId) {
        throw new LeaseLostError('Worker fenced out');
      }
      job.step = step;
      job.leaseUntilMs = leaseUntilMs;
      job.heartbeatAtMs = nowMs;
      if (progressed) job.lastProgressAtMs = nowMs;
    },

    async markAuthLocked({ jobId, workerRunId, nextStep, nowMs, leaseUntilMs }) {
      const job = jobs.get(jobId);
      if (!job || job.status !== JOB_STATUS.IN_PROGRESS || job.leaseOwner !== workerRunId) {
        throw new LeaseLostError();
      }
      job.authLocked = true;
      job.step = nextStep;
      job.leaseUntilMs = leaseUntilMs;
      job.heartbeatAtMs = nowMs;
      job.lastProgressAtMs = nowMs;
    },

    async queryTargetNotifications(uid, limit = BATCH_LIMIT) {
      const list = [];
      for (const [id, data] of notifications.entries()) {
        if (data.targetUid === uid) list.push({ id, ref: { id }, data });
      }
      list.sort((a, b) => a.id.localeCompare(b.id));
      return list.slice(0, limit);
    },

    async queryArrayNotifications(arrayField, uid, limit = BATCH_LIMIT) {
      const list = [];
      for (const [id, data] of notifications.entries()) {
        const arr = Array.isArray(data[arrayField]) ? data[arrayField] : [];
        if (arr.includes(uid)) list.push({ id, ref: { id }, data });
      }
      list.sort((a, b) => a.id.localeCompare(b.id));
      return list.slice(0, limit);
    },

    async deleteNotificationDocsBatch(uniqueDocs) {
      batchCommitCalls += 1;
      if (failOnBatchCommitCall > 0 && batchCommitCalls === failOnBatchCommitCall) {
        throw Object.assign(new Error('Simulated transient Firestore batch error'), { code: 'ABORTED' });
      }
      maxBatchSizeSeen = Math.max(maxBatchSizeSeen, uniqueDocs.length);
      assert.ok(uniqueDocs.length <= BATCH_LIMIT, `Batch exceeded ${BATCH_LIMIT}: ${uniqueDocs.length}`);
      for (const d of uniqueDocs) {
        notifications.delete(d.id);
      }
    },

    async scrubNotificationUidArraysBatch(uid, ops) {
      batchCommitCalls += 1;
      if (failOnBatchCommitCall > 0 && batchCommitCalls === failOnBatchCommitCall) {
        throw Object.assign(new Error('Simulated transient array scrub error'), { code: 'UNAVAILABLE' });
      }
      maxBatchSizeSeen = Math.max(maxBatchSizeSeen, ops.length);
      assert.ok(ops.length <= BATCH_LIMIT, `Array scrub batch exceeded ${BATCH_LIMIT}: ${ops.length}`);
      const seen = new Set();
      for (const op of ops) {
        assert.ok(!seen.has(op.id), `Duplicate doc update in single batch: ${op.id}`);
        seen.add(op.id);
        const doc = notifications.get(op.id);
        if (!doc) continue;
        if (op.removeRead && Array.isArray(doc.readByUids)) {
          doc.readByUids = doc.readByUids.filter((u) => u !== uid);
        }
        if (op.removeCompleted && Array.isArray(doc.completedByUids)) {
          doc.completedByUids = doc.completedByUids.filter((u) => u !== uid);
        }
      }
    },

    async deleteUserProfileAndOwnStaffAccess({ uid, eligibleRole, staffEmailKey }) {
      const batchIds = [];
      batchIds.push(`users/${uid}`);
      users.delete(uid);

      if (eligibleRole === 'STAFF') {
        batchIds.push(`staffAccounts/${uid}`);
        staffAccounts.delete(uid);

        const cleanEmail = String(staffEmailKey || '').trim().toLowerCase();
        if (cleanEmail) {
          for (const [inviteKey, invData] of Array.from(staffInvites.entries())) {
            if (
              inviteKey.toLowerCase() === cleanEmail ||
              String(invData.email || '').trim().toLowerCase() === cleanEmail
            ) {
              batchIds.push(`staffInvites/${inviteKey}`);
              staffInvites.delete(inviteKey);
            }
          }
        }
      }
      maxBatchSizeSeen = Math.max(maxBatchSizeSeen, batchIds.length);
    },

    async verifyCleanupComplete({ uid, eligibleRole, authActions: actions }) {
      if (forceVerificationIncomplete) {
        return { complete: false, reason: 'FORCED_INCOMPLETE_VERIFICATION' };
      }
      if (users.has(uid)) return { complete: false, reason: 'USER_PROFILE_STILL_EXISTS' };
      if (eligibleRole === 'STAFF' && staffAccounts.has(uid)) {
        return { complete: false, reason: 'STAFF_ACCOUNT_STILL_EXISTS' };
      }
      for (const data of notifications.values()) {
        if (data.targetUid === uid) return { complete: false, reason: 'TARGET_NOTIFICATIONS_REMAIN' };
        if (Array.isArray(data.readByUids) && data.readByUids.includes(uid)) {
          return { complete: false, reason: 'READ_UID_REFERENCES_REMAIN' };
        }
        if (Array.isArray(data.completedByUids) && data.completedByUids.includes(uid)) {
          return { complete: false, reason: 'COMPLETED_UID_REFERENCES_REMAIN' };
        }
      }
      const authUser = await actions.getUserSafe(uid);
      if (authUser !== null) return { complete: false, reason: 'FIREBASE_AUTH_USER_STILL_EXISTS' };
      return { complete: true, reason: 'VERIFIED' };
    },

    async finalizeJobCompleted({ jobId, uid, eligibleRole, workerRunId, nowMs, completedTtlMs }) {
      const job = jobs.get(jobId);
      if (!job) throw new LeaseLostError();
      if (job.status === JOB_STATUS.COMPLETED) return;
      if (job.status !== JOB_STATUS.IN_PROGRESS || job.leaseOwner !== workerRunId) {
        throw new LeaseLostError();
      }

      const auditId = `audit_del_${jobId}`;
      if (!auditLogs.has(auditId)) {
        auditLogs.set(auditId, {
          actorUid: 'SELF_DELETED_USER',
          actorName: 'Self-Service Account Deletion',
          actorRole: eligibleRole === 'STAFF' ? 'STAFF' : 'PUBLIC',
          action: 'SELF_ACCOUNT_DELETED',
          module: 'AUTH',
          entityId: jobId,
          summary: `Self-service account deletion completed after verification (Job: ${jobId}, Role: ${eligibleRole})`,
          createdAtMs: nowMs
        });
      }

      locks.delete(uid);
      job.status = JOB_STATUS.COMPLETED;
      job.completedAtMs = nowMs;
      job.expireAtMs = nowMs + completedTtlMs;
      delete job.targetUid;
      delete job.staffEmailKey;
      delete job.leaseOwner;
      delete job.leaseUntilMs;
      delete job.lastErrorCode;
    },

    async markJobFailedRetryable({ jobId, workerRunId, nextRetryAtMs, errorCode, nowMs }) {
      const job = jobs.get(jobId);
      if (!job || job.status !== JOB_STATUS.IN_PROGRESS || job.leaseOwner !== workerRunId) return;
      job.status = JOB_STATUS.FAILED_RETRYABLE;
      job.nextRetryAtMs = nextRetryAtMs;
      job.lastErrorCode = errorCode;
      job.updatedAtMs = nowMs;
      delete job.leaseOwner;
      delete job.leaseUntilMs;
    },

    async escalateJob({
      jobId,
      workerRunId,
      step,
      reasonCode,
      nowMs,
      escalateTtlMs,
      skipLeaseOwnerCheck = false
    }) {
      const job = jobs.get(jobId);
      if (!job || job.status === JOB_STATUS.COMPLETED || job.status === JOB_STATUS.EXPIRED_ADMIN_ALERT) return;
      if (!skipLeaseOwnerCheck && job.leaseOwner !== workerRunId) return;

      job.status = JOB_STATUS.EXPIRED_ADMIN_ALERT;
      job.lastErrorCode = reasonCode;
      job.escalatedAtMs = nowMs;
      job.expireAtMs = nowMs + escalateTtlMs;
      delete job.leaseOwner;
      delete job.leaseUntilMs;

      const notifId = `notif_del_esc_${jobId}`;
      if (!notifications.has(notifId)) {
        notifications.set(notifId, {
          targetRole: 'ADMIN',
          targetUid: '',
          category: 'ACCOUNT_DELETION_ALERT',
          title: 'Account Deletion Recovery Escalation (Admin Only)',
          message: `Job ${jobId} (${job.eligibleRole}) stopped at step ${step} after ${job.attempts} attempt(s) [${reasonCode}].`,
          published: true,
          dedupKey: `account_deletion_escalation:${jobId}`,
          readByUids: [],
          completedByUids: []
        });
      }

      const auditId = `audit_del_esc_${jobId}`;
      if (!auditLogs.has(auditId)) {
        auditLogs.set(auditId, {
          actorUid: 'SYSTEM_RECOVERY',
          actorName: 'Deletion Recovery Scheduler',
          actorRole: 'ADMIN',
          action: 'ACCOUNT_DELETION_ESCALATED',
          module: 'AUTH',
          entityId: jobId,
          summary: `Deletion job ${jobId} (${job.eligibleRole}) escalated after ${job.attempts} attempt(s) at ${step}`,
          createdAtMs: nowMs
        });
      }
    }
  };

  return {
    getNow: () => clockMs,
    advanceClock: (ms) => {
      clockMs += ms;
    },
    setFailOnBatchCommitCall: (n) => {
      failOnBatchCommitCall = n;
      batchCommitCalls = 0;
    },
    setForceVerificationIncomplete: (flag) => {
      forceVerificationIncomplete = flag;
    },
    setRenewCallHook: (fn) => {
      renewCallHook = fn;
    },
    getMaxBatchSizeSeen: () => maxBatchSizeSeen,
    users,
    admins,
    staffAccounts,
    staffInvites,
    notifications,
    jobs,
    locks,
    auditLogs,
    authUsers,
    protectedData: {
      cattle,
      cattlePhotos,
      publicCattleCards,
      donations,
      donationReceipts,
      paymentOrders,
      paymentTransactions,
      financialTransactions,
      healthRecords,
      sponsorships,
      productOrders,
      staffOperations
    },
    store,
    authActions
  };
}

test('Exports and Collection Inventory: Phase 1 exports match and ambiguous/financial collections are preserved', () => {
  assert.equal(typeof functionsIndex.deleteUserAccount, 'function');
  assert.equal(typeof functionsIndex.retryFailedAccountDeletions, 'function');
  assert.equal(typeof functionsIndex.recoverAccountDeletionJob, 'function');
  // Existing exports remain untouched
  assert.equal(typeof functionsIndex.testGeminiConnection, 'function');
  for (const key of [
    'createDonationOrder',
    'verifyDonationPayment',
    'razorpayWebhook',
    'submitUpiOrManualDonation',
    'reconcileOrRefundDonation',
    'checkDonationPaymentStatus'
  ]) {
    assert.ok(key in functionsIndex, `Missing existing export: ${key}`);
  }

  assert.ok(COLLECTION_OWNERSHIP_INVENTORY.PRESERVE_FINANCIAL_AND_LEGAL.includes('donations'));
  assert.ok(COLLECTION_OWNERSHIP_INVENTORY.PRESERVE_FINANCIAL_AND_LEGAL.includes('donation_receipts'));
  assert.ok(
    COLLECTION_OWNERSHIP_INVENTORY.PRESERVE_AMBIGUOUS_OR_SAMITI_RECORDS.some((s) =>
      s.startsWith('sponsorships')
    )
  );
  assert.ok(
    COLLECTION_OWNERSHIP_INVENTORY.PRESERVE_AMBIGUOUS_OR_SAMITI_RECORDS.some((s) =>
      s.startsWith('productOrders')
    )
  );
});

test('Security Gates: rejects missing App Check, revoked ID token, stale auth_time (>300s), and Admin accounts (HTTP 403)', async () => {
  const env = createInMemoryDeletionEnv();
  const logger = createLogSpy();
  const nowSec = Math.floor(env.getNow() / 1000);

  env.authUsers.set('pub_1', { uid: 'pub_1', email: 'bhakt@example.com' });
  env.users.set('pub_1', { userId: 'pub_1', role: 'PUBLIC', email: 'bhakt@example.com' });
  env.authUsers.set('admin_1', { uid: 'admin_1', email: 'admin@gosala.org' });
  env.admins.set('admin_1', { uid: 'admin_1', active: true });
  env.users.set('admin_1', { userId: 'admin_1', role: 'ADMIN', email: 'admin@gosala.org' });

  const handler = createDeleteUserAccountHandler({
    logger,
    nowFn: env.getNow,
    store: env.store,
    authActions: env.authActions,
    requireValidAppCheck: true,
    verifyAppCheckFn: async (token) => {
      if (token === 'valid_app_check_secret_token') return { appId: 'android_app' };
      throw new Error('bad app check');
    },
    verifyIdTokenFn: async (token, checkRevoked) => {
      assert.equal(checkRevoked, true);
      if (token === 'revoked_tok') {
        const err = new Error('Token revoked');
        err.code = 'auth/id-token-revoked';
        throw err;
      }
      if (token === 'stale_tok') {
        return {
          uid: 'pub_1',
          email: 'bhakt@example.com',
          auth_time: nowSec - 600,
          firebase: { sign_in_provider: 'google.com' }
        };
      }
      if (token === 'admin_fresh_tok') {
        return {
          uid: 'admin_1',
          email: 'admin@gosala.org',
          auth_time: nowSec - 20,
          firebase: { sign_in_provider: 'password' }
        };
      }
      if (token === 'bootstrapped_admin_tok') {
        return {
          uid: 'any_uid',
          email: 'bhagwankibaat4@gmail.com',
          auth_time: nowSec - 10,
          firebase: { sign_in_provider: 'google.com' }
        };
      }
      throw new Error('invalid token');
    }
  });

  // 1. Missing App Check -> 401
  const res1 = createMockRes();
  await handler(
    { method: 'POST', headers: { origin: ALLOWED_ORIGINS[0], authorization: 'Bearer stale_tok' } },
    res1
  );
  assert.equal(res1.statusCode, 401);
  assert.equal(res1.body.code, 'APP_CHECK_INVALID_OR_MISSING');

  // 2. Revoked ID Token -> 401
  const res2 = createMockRes();
  await handler(
    {
      method: 'POST',
      headers: {
        origin: ALLOWED_ORIGINS[0],
        authorization: 'Bearer revoked_tok',
        'x-firebase-appcheck': 'valid_app_check_secret_token'
      }
    },
    res2
  );
  assert.equal(res2.statusCode, 401);
  assert.equal(res2.body.code, 'ID_TOKEN_REVOKED');

  // 3. Stale auth_time -> 403 REAUTH_REQUIRED
  const res3 = createMockRes();
  await handler(
    {
      method: 'POST',
      headers: {
        authorization: 'Bearer stale_tok',
        'x-firebase-appcheck': 'valid_app_check_secret_token'
      }
    },
    res3
  );
  assert.equal(res3.statusCode, 403);
  assert.equal(res3.body.code, 'REAUTH_REQUIRED');

  // 4. Active /admins/{uid} Admin deletion blocked -> 403 ADMIN_DELETION_DEFERRED
  const res4 = createMockRes();
  await handler(
    {
      method: 'POST',
      headers: {
        authorization: 'Bearer admin_fresh_tok',
        'x-firebase-appcheck': 'valid_app_check_secret_token'
      }
    },
    res4
  );
  assert.equal(res4.statusCode, 403);
  assert.equal(res4.body.code, 'ADMIN_DELETION_DEFERRED');
  assert.equal(env.admins.has('admin_1'), true);
  assert.equal(env.authUsers.has('admin_1'), true);

  // 5. Bootstrapped admin email blocked -> 403
  const res5 = createMockRes();
  await handler(
    {
      method: 'POST',
      headers: {
        authorization: 'Bearer bootstrapped_admin_tok',
        'x-firebase-appcheck': 'valid_app_check_secret_token'
      }
    },
    res5
  );
  assert.equal(res5.statusCode, 403);
  assert.equal(res5.body.code, 'ADMIN_DELETION_DEFERRED');
});

test('650+ Notifications, Overlapping Array Docs, Chunking <= 250, Partial Failure & Scheduler Recovery', async () => {
  const env = createInMemoryDeletionEnv();
  const logger = createLogSpy();
  const nowSec = Math.floor(env.getNow() / 1000);
  const uid = 'pub_heavy_1';

  env.authUsers.set(uid, { uid, email: 'devotee@example.com' });
  env.users.set(uid, { userId: uid, role: 'PUBLIC', email: 'devotee@example.com' });

  // 300 targetUid notifications
  for (let i = 0; i < 300; i += 1) {
    env.notifications.set(`notif_target_${String(i).padStart(3, '0')}`, {
      targetUid: uid,
      targetRole: 'PUBLIC',
      readByUids: [],
      completedByUids: []
    });
  }
  // 250 broadcast readByUids notifications (also containing another user 'pub_other' that MUST stay)
  for (let i = 0; i < 250; i += 1) {
    env.notifications.set(`notif_read_${String(i).padStart(3, '0')}`, {
      targetUid: '',
      targetRole: 'ALL',
      readByUids: [uid, 'pub_other'],
      completedByUids: []
    });
  }
  // 100 OVERLAPPING broadcast notifications where uid is in BOTH readByUids AND completedByUids
  for (let i = 0; i < 100; i += 1) {
    env.notifications.set(`notif_both_${String(i).padStart(3, '0')}`, {
      targetUid: '',
      targetRole: 'ALL',
      readByUids: [uid, 'pub_other'],
      completedByUids: [uid, 'staff_b']
    });
  }

  assert.equal(env.notifications.size, 650);

  // Inject Partial Failure on the 2nd batch commit (during targetUid chunked deletion)
  env.setFailOnBatchCommitCall(2);

  const deleteHandler = createDeleteUserAccountHandler({
    logger,
    nowFn: env.getNow,
    store: env.store,
    authActions: env.authActions,
    verifyAppCheckFn: async () => ({ appId: 'android_app' }),
    verifyIdTokenFn: async () => ({
      uid,
      email: 'devotee@example.com',
      auth_time: nowSec - 15,
      firebase: { sign_in_provider: 'google.com' }
    })
  });

  const res = createMockRes();
  await deleteHandler(
    {
      method: 'POST',
      headers: {
        authorization: 'Bearer fresh_google_jwt_secret',
        'x-firebase-appcheck': 'fresh_appcheck_jwt_secret'
      }
    },
    res
  );

  // Partial failure -> account locked + job marked FAILED_RETRYABLE
  assert.equal(res.statusCode, 202);
  assert.equal(res.body.status, JOB_STATUS.FAILED_RETRYABLE);
  const jobId = res.body.jobId;
  assert.equal(env.authUsers.get(uid).disabled, true);
  assert.equal(env.jobs.get(jobId).status, JOB_STATUS.FAILED_RETRYABLE);

  // Clear injected failure and advance clock by 16 minutes (~15-min approximate retry interval)
  env.setFailOnBatchCommitCall(-1);
  env.advanceClock(16 * 60 * 1000);

  const schedulerHandler = createRetryFailedAccountDeletionsHandler({
    logger,
    nowFn: env.getNow,
    store: env.store,
    authActions: env.authActions
  });

  const sweepSummary = await schedulerHandler();
  assert.equal(sweepSummary.completed, 1);
  assert.equal(sweepSummary.retryable, 0);

  // Verify batch size NEVER exceeded 250
  assert.ok(env.getMaxBatchSizeSeen() <= 250, `Expected <=250, got ${env.getMaxBatchSizeSeen()}`);

  // Verify ALL 300 personal notifications deleted, ALL 350 broadcast remain with ONLY uid scrubbed
  assert.equal(env.notifications.size, 350);
  for (const data of env.notifications.values()) {
    assert.ok(!data.readByUids.includes(uid));
    assert.ok(!data.completedByUids.includes(uid));
    assert.ok(data.readByUids.includes('pub_other'));
  }

  // Verify Auth & /users/{uid} deleted + Ledger scrubbed of targetUid
  assert.equal(env.authUsers.has(uid), false);
  assert.equal(env.users.has(uid), false);
  assert.equal(env.locks.has(uid), false);
  const completedJob = env.jobs.get(jobId);
  assert.equal(completedJob.status, JOB_STATUS.COMPLETED);
  assert.equal('targetUid' in completedJob, false);
  assert.equal('staffEmailKey' in completedJob, false);
  assert.equal('leaseOwner' in completedJob, false);

  // Verify Goshala & Financial data preserved untouched
  assert.equal(env.protectedData.cattle.size, 1);
  assert.equal(env.protectedData.donations.size, 1);
  assert.equal(env.protectedData.donationReceipts.size, 1);

  // Verify ZERO secrets/PII in logs & auditLogs
  const logDump = JSON.stringify(logger.entries);
  assert.ok(!logDump.includes('devotee@example.com'));
  assert.ok(!logDump.includes('fresh_google_jwt_secret'));
  assert.ok(!logDump.includes('fresh_appcheck_jwt_secret'));
  assert.ok(!logDump.includes(uid));
});

test('Worker Crash (Stale IN_PROGRESS), Concurrent Recovery Race, and Fencing Token Protection', async () => {
  const env = createInMemoryDeletionEnv();
  const logger = createLogSpy();
  const uid = 'staff_crash_1';

  env.authUsers.set(uid, { uid, email: 'staffcrash@gosala.org', disabled: true });
  env.users.set(uid, { userId: uid, role: 'STAFF', email: 'staffcrash@gosala.org' });
  env.staffAccounts.set(uid, { uid, email: 'staffcrash@gosala.org', active: true });
  env.staffInvites.set('staffcrash@gosala.org', { email: 'staffcrash@gosala.org', active: true });
  // Preserved other staff + admin
  env.staffAccounts.set('staff_b', { uid: 'staff_b', email: 'staffb@gosala.org', active: true });
  env.staffInvites.set('staffb@gosala.org', { email: 'staffb@gosala.org', active: true });

  // Simulate a crashed Cloud Function that left job stuck IN_PROGRESS with expired leaseUntil
  const crashedJobId = 'del_crashed_job_1';
  env.locks.set(uid, { jobId: crashedJobId, createdAtMs: env.getNow() - 300_000 });
  env.jobs.set(crashedJobId, {
    jobId: crashedJobId,
    targetUid: uid,
    eligibleRole: 'STAFF',
    staffEmailKey: 'staffcrash@gosala.org',
    status: JOB_STATUS.IN_PROGRESS,
    step: JOB_STEP.CLEAN_TARGET_NOTIFS,
    authLocked: true,
    verifiedReauthAtMs: env.getNow() - 300_000,
    leaseOwner: 'wrk_dead_container',
    leaseUntilMs: env.getNow() - 60_000, // Lease EXPIRED 60s ago
    heartbeatAtMs: env.getNow() - 180_000,
    lastProgressAtMs: env.getNow() - 180_000,
    attempts: 1,
    nextRetryAtMs: env.getNow(),
    maxRetryUntilMs: env.getNow() + MAX_RETRY_WINDOW_MS
  });

  // 1. Concurrent Scheduler Sweep Race: two sweeps invoked in parallel on the SAME stale IN_PROGRESS job
  const workerA = createRetryFailedAccountDeletionsHandler({
    logger,
    nowFn: env.getNow,
    store: env.store,
    authActions: env.authActions
  });
  const workerB = createRetryFailedAccountDeletionsHandler({
    logger,
    nowFn: env.getNow,
    store: env.store,
    authActions: env.authActions
  });

  const [sumA, sumB] = await Promise.all([workerA(), workerB()]);
  // Exactly ONE worker wins the transaction claim & completes; the other skips via active lease!
  assert.equal(sumA.completed + sumB.completed, 1);
  assert.equal(sumA.skippedLocked + sumB.skippedLocked, 1);

  // Verify Staff crash account/invite deleted while Staff B preserved
  assert.equal(env.staffAccounts.has(uid), false);
  assert.equal(env.staffInvites.has('staffcrash@gosala.org'), false);
  assert.equal(env.staffAccounts.has('staff_b'), true);
  assert.equal(env.staffInvites.has('staffb@gosala.org'), true);
  assert.equal(env.jobs.get(crashedJobId).status, JOB_STATUS.COMPLETED);

  // 2. Explicit Fencing Token test: if leaseOwner changes mid-run, worker immediately stops without finalizing
  const env2 = createInMemoryDeletionEnv();
  const uid2 = 'pub_fence_1';
  env2.authUsers.set(uid2, { uid: uid2, email: 'fence@example.com' });
  env2.users.set(uid2, { userId: uid2, role: 'PUBLIC', email: 'fence@example.com' });
  const nowSec2 = Math.floor(env2.getNow() / 1000);
  env2.setRenewCallHook(({ jobId, step, jobs }) => {
    if (step === JOB_STEP.CLEAN_PROFILE_STAFF) {
      // Simulate lease stolen by another worker
      const j = jobs.get(jobId);
      j.leaseOwner = 'wrk_newer_winner';
    }
  });
  const handler2 = createDeleteUserAccountHandler({
    logger: createLogSpy(),
    nowFn: env2.getNow,
    store: env2.store,
    authActions: env2.authActions,
    verifyAppCheckFn: async () => ({ appId: 'app' }),
    verifyIdTokenFn: async () => ({
      uid: uid2,
      email: 'fence@example.com',
      auth_time: nowSec2 - 10,
      firebase: { sign_in_provider: 'password' }
    })
  });
  const resFence = createMockRes();
  await handler2(
    {
      method: 'POST',
      headers: { authorization: 'Bearer p_tok', 'x-firebase-appcheck': 'ac_tok' }
    },
    resFence
  );
  assert.equal(resFence.body.status, 'SKIPPED_LEASE_LOST');
  assert.equal(env2.users.has(uid2), true); // Did NOT delete after losing lease!
});

test('Auth User Not Found, False-Completion Guard, and Max-Retries/7-Day Admin Escalation Security', async () => {
  // Part A: auth/user-not-found already deleted in Firebase Auth, Firestore cleanup still succeeds
  const env = createInMemoryDeletionEnv();
  const uid = 'pub_no_auth';
  env.users.set(uid, { userId: uid, role: 'PUBLIC', email: 'ghost@example.com' });
  env.notifications.set('n_ghost', { targetUid: uid, readByUids: [], completedByUids: [] });
  env.locks.set(uid, { jobId: 'del_ghost_1', createdAtMs: env.getNow() - 10_000 });
  env.jobs.set('del_ghost_1', {
    jobId: 'del_ghost_1',
    targetUid: uid,
    eligibleRole: 'PUBLIC',
    staffEmailKey: null,
    status: JOB_STATUS.FAILED_RETRYABLE,
    step: JOB_STEP.CLEAN_TARGET_NOTIFS,
    authLocked: true,
    verifiedReauthAtMs: env.getNow() - 10_000,
    attempts: 1,
    nextRetryAtMs: env.getNow() - 1000,
    maxRetryUntilMs: env.getNow() + MAX_RETRY_WINDOW_MS
  });

  // First test verification gate blocking false COMPLETED when something remains
  env.setForceVerificationIncomplete(true);
  const scheduler = createRetryFailedAccountDeletionsHandler({
    logger: createLogSpy(),
    nowFn: env.getNow,
    store: env.store,
    authActions: env.authActions
  });
  const blockedSweep = await scheduler();
  assert.equal(blockedSweep.completed, 0);
  assert.equal(blockedSweep.retryable, 1);
  assert.equal(env.jobs.get('del_ghost_1').status, JOB_STATUS.FAILED_RETRYABLE);

  // Now lift forced incomplete check and run recovery after clock passes retry backoff
  env.setForceVerificationIncomplete(false);
  env.advanceClock(60 * 60 * 1000);
  const okSweep = await scheduler();
  assert.equal(okSweep.completed, 1);
  assert.equal(env.users.has(uid), false);
  assert.equal(env.notifications.has('n_ghost'), false);
  assert.equal(env.jobs.get('del_ghost_1').status, JOB_STATUS.COMPLETED);

  // Part B: 7-day / 5-attempt limit creates non-PII Admin escalation alert + Admin Recovery recovers it cleanly
  const envEsc = createInMemoryDeletionEnv();
  const loggerEsc = createLogSpy();
  const uidEsc = 'staff_esc_1';
  envEsc.authUsers.set(uidEsc, { uid: uidEsc, email: 'private.staff@gosala.org', disabled: true });
  envEsc.users.set(uidEsc, { userId: uidEsc, role: 'STAFF', email: 'private.staff@gosala.org' });
  envEsc.staffAccounts.set(uidEsc, { uid: uidEsc, email: 'private.staff@gosala.org', active: true });
  envEsc.admins.set('admin_boss', { uid: 'admin_boss', active: true });

  const escJobId = 'del_esc_job_9';
  envEsc.locks.set(uidEsc, { jobId: escJobId, createdAtMs: envEsc.getNow() - 8 * 86400_000 });
  envEsc.jobs.set(escJobId, {
    jobId: escJobId,
    targetUid: uidEsc,
    eligibleRole: 'STAFF',
    staffEmailKey: 'private.staff@gosala.org',
    status: JOB_STATUS.FAILED_RETRYABLE,
    step: JOB_STEP.CLEAN_UID_ARRAYS,
    authLocked: true,
    verifiedReauthAtMs: envEsc.getNow() - 8 * 86400_000,
    attempts: MAX_RECOVERY_ATTEMPTS,
    nextRetryAtMs: envEsc.getNow() - 1000,
    maxRetryUntilMs: envEsc.getNow() - 60_000 // Past 7-day window
  });

  const escScheduler = createRetryFailedAccountDeletionsHandler({
    logger: loggerEsc,
    nowFn: envEsc.getNow,
    store: envEsc.store,
    authActions: envEsc.authActions
  });
  const escSweep = await escScheduler();
  assert.equal(escSweep.escalated, 1);
  assert.equal(envEsc.jobs.get(escJobId).status, JOB_STATUS.EXPIRED_ADMIN_ALERT);

  const alertNotif = envEsc.notifications.get(`notif_del_esc_${escJobId}`);
  assert.ok(alertNotif);
  assert.equal(alertNotif.targetRole, 'ADMIN');
  assert.equal(alertNotif.category, 'ACCOUNT_DELETION_ALERT');
  assert.ok(!JSON.stringify(alertNotif).includes('private.staff@gosala.org'));
  assert.ok(!JSON.stringify(alertNotif).includes(uidEsc));

  // Admin Recovery endpoint rejects arbitrary raw UID and recovers verified escJobId cleanly
  const adminRecoveryHandler = createRecoverAccountDeletionJobHandler({
    logger: loggerEsc,
    nowFn: envEsc.getNow,
    store: envEsc.store,
    authActions: envEsc.authActions,
    verifyAppCheckFn: async () => ({ appId: 'app' }),
    verifyIdTokenFn: async (tok) => {
      if (tok === 'public_tok') return { uid: 'random_pub', email: 'pub@x.com' };
      return { uid: 'admin_boss', email: 'boss@gosala.org', admin: true };
    },
    lookupAdminRoleFn: envEsc.store.isUidAdmin
  });

  const nonAdminRes = createMockRes();
  await adminRecoveryHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer public_tok', 'x-firebase-appcheck': 'ac' },
      body: { jobId: escJobId }
    },
    nonAdminRes
  );
  assert.equal(nonAdminRes.statusCode, 403);

  const badUidRes = createMockRes();
  await adminRecoveryHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer admin_tok', 'x-firebase-appcheck': 'ac' },
      body: { jobId: uidEsc } // Attempting to pass raw UID instead of del_* jobId fails!
    },
    badUidRes
  );
  assert.equal(badUidRes.statusCode, 400);

  const okAdminRes = createMockRes();
  await adminRecoveryHandler(
    {
      method: 'POST',
      headers: { authorization: 'Bearer admin_tok', 'x-firebase-appcheck': 'ac' },
      body: { jobId: escJobId }
    },
    okAdminRes
  );
  assert.equal(okAdminRes.statusCode, 200);
  assert.equal(envEsc.jobs.get(escJobId).status, JOB_STATUS.COMPLETED);
  assert.equal(envEsc.authUsers.has(uidEsc), false);
  assert.equal(envEsc.staffAccounts.has(uidEsc), false);
});
