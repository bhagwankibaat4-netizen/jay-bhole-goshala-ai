import assert from 'node:assert/strict';
import fs from 'node:fs';
import test, { after, before, beforeEach } from 'node:test';
import {
  assertFails,
  assertSucceeds,
  initializeTestEnvironment
} from '@firebase/rules-unit-testing';
import {
  doc,
  getDoc,
  serverTimestamp,
  setDoc,
  updateDoc
} from 'firebase/firestore';

const PROJECT_ID = 'demo-jay-bhole-goshala-rules';
const RULES = fs.readFileSync(new URL('../firestore.rules', import.meta.url), 'utf8');

let testEnv;

before(async () => {
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules: RULES
    }
  });
});

beforeEach(async () => {
  await testEnv.clearFirestore();
});

after(async () => {
  if (testEnv) await testEnv.cleanup();
});

function adminCtx(uid = 'admin_1') {
  return testEnv.authenticatedContext(uid, {
    email: 'bhagwankibaat4@gmail.com',
    email_verified: true
  });
}

function publicCtx(uid = 'pub_1', email = 'donor@example.com', emailVerified = true) {
  return testEnv.authenticatedContext(uid, {
    email,
    email_verified: emailVerified
  });
}

test('users: blocks email spoofing on create and allows matching token email', async () => {
  const db = publicCtx('pub_1', 'real@example.com').firestore();
  await assertFails(
    setDoc(doc(db, 'users/pub_1'), {
      userId: 'pub_1',
      displayName: 'Donor',
      email: 'spoofed@example.com',
      role: 'PUBLIC',
      preferredLanguage: 'hi',
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    })
  );
  await assertSucceeds(
    setDoc(doc(db, 'users/pub_1'), {
      userId: 'pub_1',
      displayName: 'Donor',
      email: 'real@example.com',
      role: 'PUBLIC',
      preferredLanguage: 'hi',
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    })
  );
});

test('staffAccounts: blocks claiming staffInvite when email is unverified', async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await setDoc(doc(ctx.firestore(), 'staffInvites/staff@example.com'), {
      email: 'staff@example.com',
      name: 'Ramesh',
      designation: 'Gausevak',
      monthlySalary: 12000,
      active: true,
      permissions: { cattle: ['VIEW'] },
      createdBy: 'admin_1',
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
  });

  const unverifiedDb = publicCtx('staff_u1', 'staff@example.com', false).firestore();
  await assertFails(
    setDoc(doc(unverifiedDb, 'staffAccounts/staff_u1'), {
      uid: 'staff_u1',
      email: 'staff@example.com',
      name: 'Ramesh',
      designation: 'Gausevak',
      monthlySalary: 12000,
      active: true,
      permissions: { cattle: ['VIEW'] },
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    })
  );

  const verifiedDb = publicCtx('staff_u1', 'staff@example.com', true).firestore();
  await assertSucceeds(
    setDoc(doc(verifiedDb, 'staffAccounts/staff_u1'), {
      uid: 'staff_u1',
      email: 'staff@example.com',
      name: 'Ramesh',
      designation: 'Gausevak',
      monthlySalary: 12000,
      active: true,
      permissions: { cattle: ['VIEW'] },
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    })
  );
});

test('cattlePhotos: blocks mutating uploadedBy or createdAt on update', async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await setDoc(doc(ctx.firestore(), 'cattlePhotos/cow_1'), {
      cattleId: 'cow_1',
      photoUrl: 'https://firebasestorage.googleapis.com/v0/b/x/o/old.jpg',
      storagePath: 'cattle_photos/cow_1/old.jpg',
      uploadedBy: 'admin_1',
      createdAt: new Date('2026-01-01T00:00:00Z'),
      updatedAt: new Date('2026-01-01T00:00:00Z')
    });
  });

  const db = adminCtx('admin_1').firestore();
  await assertFails(
    updateDoc(doc(db, 'cattlePhotos/cow_1'), {
      uploadedBy: 'other_user',
      updatedAt: serverTimestamp()
    })
  );
});

test('donations: blocks direct client VERIFIED_SUCCESS write and allows Admin archive on verified donation', async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await setDoc(doc(ctx.firestore(), 'donations/don_pending'), {
      donorUid: 'pub_1',
      donorName: 'Donor',
      donorPhone: '9999999999',
      purpose: 'GAU_SEVA',
      amountInr: 501,
      paymentMode: 'UPI',
      paymentProviderRef: 'UTR1234567890',
      paymentStatus: 'PENDING_VERIFICATION',
      recordedBy: 'pub_1',
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
    await setDoc(doc(ctx.firestore(), 'donations/don_verified'), {
      donorUid: 'pub_1',
      donorName: 'Donor',
      donorPhone: '9999999999',
      purpose: 'GAU_SEVA',
      amountInr: 501,
      paymentMode: 'RAZORPAY',
      paymentProviderRef: 'pay_123',
      paymentStatus: 'VERIFIED_SUCCESS',
      recordedBy: 'pub_1',
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
  });

  const admDb = adminCtx('admin_1').firestore();
  await assertFails(
    updateDoc(doc(admDb, 'donations/don_pending'), {
      paymentStatus: 'VERIFIED_SUCCESS',
      updatedAt: serverTimestamp()
    })
  );
  await assertSucceeds(
    updateDoc(doc(admDb, 'donations/don_verified'), {
      archived: true,
      updatedAt: serverTimestamp()
    })
  );
});

test('donationReceipts, donation_receipts, and donationAuditLogs are strictly backend-only for writes', async () => {
  const admDb = adminCtx('admin_1').firestore();
  const pubDb = publicCtx('pub_1').firestore();

  await assertFails(setDoc(doc(admDb, 'donationReceipts/r1'), { donorUid: 'pub_1', amountInr: 501 }));
  await assertFails(setDoc(doc(admDb, 'donation_receipts/r1'), { donorUid: 'pub_1', amountInr: 501 }));
  await assertFails(setDoc(doc(admDb, 'donationAuditLogs/a1'), { action: 'VERIFY_PAYMENT' }));
  await assertFails(setDoc(doc(pubDb, 'donationReceipts/r2'), { donorUid: 'pub_1', amountInr: 501 }));

  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await setDoc(doc(ctx.firestore(), 'donationReceipts/r_ok'), {
      donorUid: 'pub_1',
      receiptNumber: 'JBGS-001',
      amountInr: 501
    });
    await setDoc(doc(ctx.firestore(), 'donationAuditLogs/a_ok'), {
      action: 'VERIFY_PAYMENT'
    });
  });

  await assertSucceeds(getDoc(doc(admDb, 'donationReceipts/r_ok')));
  await assertSucceeds(getDoc(doc(pubDb, 'donationReceipts/r_ok')));
  await assertSucceeds(getDoc(doc(admDb, 'donationAuditLogs/a_ok')));
  await assertFails(getDoc(doc(pubDb, 'donationAuditLogs/a_ok')));
});

test('notifications: enforces createdBy == request.auth.uid on create', async () => {
  const admDb = adminCtx('admin_1').firestore();
  await assertFails(
    setDoc(doc(admDb, 'notifications/n_spoof'), {
      title: 'Test',
      message: 'Hello',
      targetRole: 'ALL',
      createdBy: 'someone_else',
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    })
  );
});
