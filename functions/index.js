'use strict';

/**
 * Firebase Functions entry point for Jay Bhole Gosala Samiti.
 * Exports the secure Admin-only `testGeminiConnection` diagnostic function
 * and Online Donation / Payment Verification Cloud Functions.
 */
const { testGeminiConnection } = require('./firebase-diagnostics.js');
const {
  createDonationOrder,
  verifyDonationPayment,
  razorpayWebhook,
  submitUpiOrManualDonation,
  reconcileOrRefundDonation,
  checkDonationPaymentStatus
} = require('./donations-payments.js');
const {
  deleteUserAccount,
  retryFailedAccountDeletions,
  recoverAccountDeletionJob
} = require('./account-deletion.js');

exports.testGeminiConnection = testGeminiConnection;
exports.createDonationOrder = createDonationOrder;
exports.verifyDonationPayment = verifyDonationPayment;
exports.razorpayWebhook = razorpayWebhook;
exports.submitUpiOrManualDonation = submitUpiOrManualDonation;
exports.reconcileOrRefundDonation = reconcileOrRefundDonation;
exports.checkDonationPaymentStatus = checkDonationPaymentStatus;
exports.deleteUserAccount = deleteUserAccount;
exports.retryFailedAccountDeletions = retryFailedAccountDeletions;
exports.recoverAccountDeletionJob = recoverAccountDeletionJob;
