import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const require = createRequire(import.meta.url);
const __dirname = path.dirname(fileURLToPath(import.meta.url));
const app = require('./app.js');
const qr = require('./qrcode.js');

test('Routing: Root URL (/) and /index.html open Home Dashboard, NEVER Invalid QR', () => {
  assert.deepEqual(app.resolveRoute('/', ''), { view: 'home', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/index.html', ''), { view: 'home', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/', '?utm_source=whatsapp'), { view: 'home', animalCode: null, cattleId: null });
});

test('Routing: Valid /cattle/{validCattleId} and query lookup route to Cattle QR validation page', () => {
  assert.deepEqual(app.resolveRoute('/cattle/JBGS-G-357', ''), { view: 'cattle', animalCode: 'JBGS-G-357', cattleId: 'JBGS-G-357' });
  assert.deepEqual(app.resolveRoute('/cattle/jbgs-g-357/', ''), { view: 'cattle', animalCode: 'JBGS-G-357', cattleId: 'jbgs-g-357' });
  assert.deepEqual(app.resolveRoute('/', '?id=JBGS-G-357'), { view: 'cattle', animalCode: 'JBGS-G-357', cattleId: 'JBGS-G-357' });
  assert.deepEqual(app.resolveRoute('/', '?code=jbgs_01'), { view: 'cattle', animalCode: 'JBGS_01', cattleId: 'jbgs_01' });
});

test('Routing: Invalid QR routes stay strictly separated from Home Dashboard', () => {
  assert.deepEqual(app.resolveRoute('/cattle', ''), { view: 'invalid_qr', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/cattle/', ''), { view: 'invalid_qr', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/cattle/a b c', ''), { view: 'invalid_qr', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/cattle/../../etc', ''), { view: 'invalid_qr', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/cattle/JBGS-G-357/extra', ''), { view: 'invalid_qr', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/', '?id='), { view: 'invalid_qr', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/', '?id=invalid id'), { view: 'invalid_qr', animalCode: null, cattleId: null });
});

test('Routing: Unknown non-QR routes resolve to dedicated Not Found view, not Invalid QR', () => {
  assert.deepEqual(app.resolveRoute('/other/JBGS-G-357', ''), { view: 'not_found', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/unknown-page', ''), { view: 'not_found', animalCode: null, cattleId: null });
});

test('Firebase Hosting config preserves hosting public dir, /cattle/** rewrite, and SPA fallback', () => {
  const firebaseJsonPath = path.resolve(__dirname, '..', 'firebase.json');
  const config = JSON.parse(fs.readFileSync(firebaseJsonPath, 'utf8'));
  assert.equal(config.hosting.public, 'hosting');
  assert.equal(config.storage.rules, 'storage.rules');
  assert.ok(Array.isArray(config.hosting.rewrites));
  assert.ok(
    config.hosting.rewrites.some((r) => r.source === '/cattle/**' && r.destination === '/index.html'),
    'Expected /cattle/** rewrite to /index.html'
  );
  assert.ok(
    config.hosting.rewrites.some((r) => r.source === '**' && r.destination === '/index.html'),
    'Expected catch-all ** rewrite to /index.html'
  );
});

test('Scenario 1 & 2: Extracts valid Animal Code from Google Lens /cattle/ URLs', () => {
  assert.equal(app.extractAnimalCodeFromLocation('/cattle/JBGS-G-357', ''), 'JBGS-G-357');
  assert.equal(app.extractAnimalCodeFromLocation('/cattle/jbgs-g-357/', ''), 'JBGS-G-357');
  assert.equal(app.extractAnimalCodeFromLocation('/', '?id=JBGS-G-357'), 'JBGS-G-357');
  assert.equal(
    app.buildFirestoreDocumentUrl('JBGS-G-357'),
    'https://firestore.googleapis.com/v1/projects/gen-lang-client-0821187064/databases/ai-studio-android-5ee9bbf0-cdf7-4202-8155-b40c385da917/documents/publicCattleCards/JBGS-G-357'
  );
});

test('Scenario 7: Rejects invalid QR URLs, path traversal, and malformed IDs', () => {
  assert.equal(app.extractAnimalCodeFromLocation('/', ''), null);
  assert.equal(app.extractAnimalCodeFromLocation('/cattle/', ''), null);
  assert.equal(app.extractAnimalCodeFromLocation('/cattle/a b c', ''), null);
  assert.equal(app.extractAnimalCodeFromLocation('/cattle/../../etc', ''), null);
  assert.equal(app.extractAnimalCodeFromLocation('/other/JBGS-G-357', ''), null);
});

test('Scenario 4 & 5: Parses Admin-approved Firestore public card cleanly without fabricating missing fields', () => {
  const sampleDoc = {
    fields: {
      animalCode: { stringValue: 'JBGS-G-357' },
      name: { stringValue: 'कामधेनु गौमाता' },
      category: { stringValue: 'COW' },
      breed: { stringValue: 'गिर (Gir)' },
      sex: { stringValue: 'FEMALE' },
      ageText: { stringValue: '4 वर्ष' },
      birthDate: { stringValue: '2022-03-18' },
      colour: { stringValue: 'सफेद-लाल' },
      entryDate: { stringValue: '2024-01-10' },
      healthStatus: { stringValue: 'HEALTHY' },
      vaccinationSummary: { stringValue: 'FMD टीका पूर्ण' },
      lastHealthCheckup: { stringValue: '' },
      identificationMarks: { stringValue: 'माथे पर सफेद तिलक' },
      photoUrl: { stringValue: 'https://firebasestorage.googleapis.com/v0/b/gen-lang-client-0821187064.firebasestorage.app/o/cow.jpg?alt=media' },
      publicApproved: { booleanValue: true }
    }
  };

  const card = app.parsePublicCattleDocument(sampleDoc);
  assert.ok(card);
  assert.equal(card.animalCode, 'JBGS-G-357');
  assert.equal(card.name, 'कामधेनु गौमाता');
  assert.equal(card.healthStatus, 'HEALTHY');
  assert.equal(card.lastHealthCheckup, '');
  assert.equal(card.qrUrl, 'https://gen-lang-client-0821187064.web.app/cattle/JBGS-G-357');
  assert.equal(card.goshalaAddressHi, 'ग्राम – मेहदोरा, विकासखंड – पोरसा, जिला – मुरैना, मध्य प्रदेश, भारत।');
});

test('Scenario 6: Blocks unapproved cows and rejects unsafe javascript: image URLs (XSS guard)', () => {
  const unapprovedDoc = {
    fields: {
      animalCode: { stringValue: 'JBGS-G-999' },
      name: { stringValue: 'निजी गाय' },
      publicApproved: { booleanValue: false }
    }
  };
  assert.equal(app.parsePublicCattleDocument(unapprovedDoc), null);

  assert.equal(app.isSafeHttpOrDataImageUrl('javascript:alert(1)'), false);
  assert.equal(app.isSafeHttpOrDataImageUrl('http://insecure.example/a.jpg'), false);
  assert.equal(app.isSafeHttpOrDataImageUrl('https://firebasestorage.googleapis.com/v0/b/x/o/y.jpg'), true);
  assert.equal(app.isSafeHttpOrDataImageUrl('data:image/jpeg;base64,/9j/4AAQSkZJRg=='), true);
});

test('Scenario 10: Builds bilingual WhatsApp share URL and valid QR code matrix', () => {
  const card = {
    animalCode: 'JBGS-G-357',
    name: 'कामधेनु गौमाता',
    breed: 'गिर',
    healthStatus: 'HEALTHY',
    goshalaNameHi: 'जय भोले गौशाला समिति',
    goshalaNameEn: 'Jay Bhole Gosala Samiti',
    qrUrl: 'https://gen-lang-client-0821187064.web.app/cattle/JBGS-G-357'
  };
  const waHi = app.buildWhatsAppShareUrl(card, 'hi');
  assert.ok(waHi.startsWith('https://wa.me/?text='));
  assert.ok(decodeURIComponent(waHi).includes(card.qrUrl));

  const mat = qr.generateMatrix(card.qrUrl);
  assert.ok(mat.size >= 29, 'Expected QR version >= 3 for HTTPS URL');
  assert.equal(mat.modules[0][0], 1, 'Top-left finder corner must be dark');
  assert.equal(mat.modules[0][mat.size - 1], 1, 'Top-right finder corner must be dark');
  assert.equal(mat.modules[mat.size - 1][0], 1, 'Bottom-left finder corner must be dark');
});

test('Full Cattle Profile: Parses weightKg, shedNumber, sponsorship, healthHistory arrayValue, and feedSummary mapValue without leaking private fields', () => {
  const fullDoc = {
    fields: {
      animalCode: { stringValue: 'JBGS-G-357' },
      name: { stringValue: 'कामधेनु गौमाता' },
      category: { stringValue: 'COW' },
      breed: { stringValue: 'गिर (Gir)' },
      sex: { stringValue: 'FEMALE' },
      ageText: { stringValue: '5 वर्ष' },
      birthDate: { stringValue: '2021-04-12' },
      colour: { stringValue: 'लाल-सफेद' },
      weightKg: { doubleValue: 425.5 },
      entryDate: { stringValue: '2024-02-01' },
      shedNumber: { stringValue: 'Shed-B2' },
      healthStatus: { stringValue: 'UNDER_TREATMENT' },
      vaccinationSummary: { stringValue: 'FMD व HS टीका पूर्ण' },
      lastHealthCheckup: { stringValue: 'पैर का उपचार • 2026-11-24' },
      identificationMarks: { stringValue: 'माथे पर सफेद तिलक' },
      sponsorshipAvailable: { booleanValue: true },
      monthlySupportInr: { integerValue: '2100' },
      photoUrl: { stringValue: 'https://firebasestorage.googleapis.com/v0/b/gen-lang-client-0821187064.firebasestorage.app/o/cattle_photos%2Fcow.jpg?alt=media' },
      publicApproved: { booleanValue: true },
      notes: { stringValue: 'PRIVATE_SHOULD_NOT_APPEAR' },
      healthHistory: {
        arrayValue: {
          values: [
            {
              mapValue: {
                fields: {
                  recordType: { stringValue: 'TREATMENT' },
                  title: { stringValue: 'पैर की चोट का उपचार' },
                  medicine: { stringValue: 'एंटीसेप्टिक ड्रेसिंग' },
                  vetName: { stringValue: 'डॉ. शर्मा' },
                  weightKg: { doubleValue: 425.5 },
                  nextFollowUpDate: { stringValue: '2026-12-02' },
                  dateStr: { stringValue: '2026-11-24' },
                  costInr: { integerValue: '500' }
                }
              }
            }
          ]
        }
      },
      feedSummary: {
        mapValue: {
          fields: {
            logDate: { stringValue: '2026-11-27' },
            greenFodderKg: { doubleValue: 180 },
            dryFodderBhusaKg: { doubleValue: 220 },
            concentrateKg: { doubleValue: 45 },
            waterLiters: { doubleValue: 900 },
            shedCleaned: { booleanValue: true }
          }
        }
      }
    }
  };

  const profile = app.parsePublicCattleDocument(fullDoc);
  assert.ok(profile);
  assert.equal(profile.weightKg, 425.5);
  assert.equal(profile.shedNumber, 'Shed-B2');
  assert.equal(profile.sponsorshipAvailable, true);
  assert.equal(profile.monthlySupportInr, 2100);
  assert.equal(profile.healthHistory.length, 1);
  assert.equal(profile.healthHistory[0].recordType, 'TREATMENT');
  assert.equal(profile.healthHistory[0].title, 'पैर की चोट का उपचार');
  assert.equal(profile.healthHistory[0].medicine, 'एंटीसेप्टिक ड्रेसिंग');
  assert.equal(profile.healthHistory[0].vetName, 'डॉ. शर्मा');
  assert.equal(profile.healthHistory[0].nextFollowUpDate, '2026-12-02');
  assert.equal(profile.healthHistory[0].costInr, undefined);
  assert.equal(profile.notes, undefined);

  assert.ok(profile.feedSummary);
  assert.equal(profile.feedSummary.logDate, '2026-11-27');
  assert.equal(profile.feedSummary.greenFodderKg, 180);
  assert.equal(profile.feedSummary.dryFodderBhusaKg, 220);
  assert.equal(profile.feedSummary.concentrateKg, 45);
  assert.equal(profile.feedSummary.waterLiters, 900);
  assert.equal(profile.feedSummary.shedCleaned, true);
});

test('Full Cattle Profile HTML contains top photo hero, weight/shed/entry/health/feed sections, and photo lightbox', () => {
  const html = fs.readFileSync(path.resolve(__dirname, 'index.html'), 'utf8');
  const requiredIds = [
    'homeDashboard',
    'loadingState',
    'errorState',
    'cowCard',
    'cowPhotoFrame',
    'cowPhoto',
    'photoPlaceholderNotice',
    'valAnimalCode',
    'valWeight',
    'valEntryDate',
    'valShedNumber',
    'healthHistoryList',
    'feedSummarySection',
    'valGreenFodder',
    'valSponsorship',
    'photoLightbox',
    'qrCanvas'
  ];
  for (const id of requiredIds) {
    assert.ok(html.includes(`id="${id}"`), `Expected hosting/index.html to include id="${id}"`);
  }
});

test('Cattle collection fallback: Queries Firestore cattle collection by animalCode + publicApproved, resolves photoStoragePath, and strips private notes/createdBy', async () => {
  const queryPayload = app.buildCattleQueryPayload('jbgs-g-357');
  assert.equal(queryPayload.structuredQuery.from[0].collectionId, 'cattle');
  assert.equal(queryPayload.structuredQuery.where.compositeFilter.filters[0].fieldFilter.value.stringValue, 'JBGS-G-357');
  assert.equal(queryPayload.structuredQuery.where.compositeFilter.filters[1].fieldFilter.value.booleanValue, true);

  const storageHttps = app.buildFirebaseStorageMediaUrl('cattle_photos/cow_doc_1/photo_123.jpg');
  assert.equal(
    storageHttps,
    'https://firebasestorage.googleapis.com/v0/b/gen-lang-client-0821187064.firebasestorage.app/o/cattle_photos%2Fcow_doc_1%2Fphoto_123.jpg?alt=media'
  );

  // Mock fetch: publicCattleCards returns 404 -> falls back to cattle collection runQuery -> returns real cattle doc
  const calls = [];
  const mockFetch = async (url, opts) => {
    calls.push({ url, method: opts.method });
    if (url.includes('/publicCattleCards/JBGS-G-357')) {
      return { ok: false, status: 404 };
    }
    if (url.endsWith(':runQuery') && opts.method === 'POST') {
      return {
        ok: true,
        status: 200,
        json: async () => [
          {
            document: {
              name: 'projects/gen-lang-client-0821187064/databases/ai-studio-android-5ee9bbf0-cdf7-4202-8155-b40c385da917/documents/cattle/doc_lakshmi',
              fields: {
                animalCode: { stringValue: 'JBGS-G-357' },
                name: { stringValue: 'लक्ष्मी' },
                category: { stringValue: 'COW' },
                breed: { stringValue: 'साहीवाल' },
                sex: { stringValue: 'FEMALE' },
                ageText: { stringValue: '5 वर्ष' },
                colour: { stringValue: 'भूरा' },
                weightKg: { doubleValue: 390 },
                entryDate: { stringValue: '2024-06-15' },
                shedNumber: { stringValue: 'Shed-A2' },
                healthStatus: { stringValue: 'HEALTHY' },
                photoStoragePath: { stringValue: 'cattle_photos/doc_lakshmi/photo_1700.jpg' },
                publicApproved: { booleanValue: true },
                notes: { stringValue: 'PRIVATE_INTERNAL_NOTE_MUST_BE_STRIPPED' },
                createdBy: { stringValue: 'admin_uid_secret' }
              }
            }
          }
        ]
      };
    }
    return { ok: false, status: 404 };
  };

  const result = await app.fetchCattleRecordFromFirestore('JBGS-G-357', mockFetch);
  assert.equal(result.status, 'ok');
  assert.ok(result.card);
  assert.equal(result.card.animalCode, 'JBGS-G-357');
  assert.equal(result.card.name, 'लक्ष्मी');
  assert.equal(result.card.shedNumber, 'Shed-A2');
  assert.equal(result.card.weightKg, 390);
  assert.equal(
    result.card.photoUrl,
    'https://firebasestorage.googleapis.com/v0/b/gen-lang-client-0821187064.firebasestorage.app/o/cattle_photos%2Fdoc_lakshmi%2Fphoto_1700.jpg?alt=media'
  );
  assert.equal(result.card.notes, undefined);
  assert.equal(result.card.createdBy, undefined);
  assert.equal(calls.length, 2);

  // When publicCattleCards is 404 and cattle collection returns 403 (Zero-Trust locked), returns clean not_found_cattle
  const lockedFetch = async (url) => {
    if (url.includes('/publicCattleCards/')) return { ok: false, status: 404 };
    return { ok: false, status: 403 };
  };
  const notFoundRes = await app.fetchCattleRecordFromFirestore('JBGS-G-999', lockedFetch);
  assert.equal(notFoundRes.status, 'not_found_cattle');
  assert.equal(notFoundRes.card, null);
});

test('URL path cattleId extraction preserves case-sensitive Firestore document IDs and fetches /cattle/{cattleId}', async () => {
  assert.equal(app.extractCattleIdFromPath('/cattle/JBGS-G-357', ''), 'JBGS-G-357');
  assert.equal(app.extractCattleIdFromPath('/cattle/aBcDeFgHiJk12345/', ''), 'aBcDeFgHiJk12345');
  assert.equal(app.extractCattleIdFromPath('/cattle/', ''), null);
  assert.equal(app.extractCattleIdFromPath('/cattle/invalid id', ''), null);
  assert.equal(app.extractCattleIdFromPath('/cattle/a/extra', ''), null);

  const route = app.resolveRoute('/cattle/aBcDeFgHiJk12345', '');
  assert.equal(route.view, 'cattle');
  assert.equal(route.cattleId, 'aBcDeFgHiJk12345');
  assert.equal(route.animalCode, 'ABCDEFGHIJK12345');

  const visitedUrls = [];
  const mockDirectFetch = async (url, opts) => {
    visitedUrls.push({ url, method: opts.method });
    if (url.endsWith('/documents/cattle/aBcDeFgHiJk12345')) {
      return {
        ok: true,
        status: 200,
        json: async () => ({
          fields: {
            animalCode: { stringValue: 'JBGS-G-357' },
            name: { stringValue: 'लक्ष्मी' },
            category: { stringValue: 'COW' },
            breed: { stringValue: 'गिर' },
            sex: { stringValue: 'FEMALE' },
            healthStatus: { stringValue: 'HEALTHY' },
            photoUri: { stringValue: 'https://firebasestorage.googleapis.com/v0/b/gen-lang-client-0821187064.firebasestorage.app/o/lakshmi.jpg?alt=media' },
            publicApproved: { booleanValue: true }
          }
        })
      };
    }
    return { ok: false, status: 404 };
  };

  const res = await app.fetchCattleRecordFromFirestore('aBcDeFgHiJk12345', mockDirectFetch);
  assert.equal(res.status, 'ok');
  assert.equal(res.card.name, 'लक्ष्मी');
  assert.equal(res.card.animalCode, 'JBGS-G-357');
  assert.ok(visitedUrls.some((c) => c.url.endsWith('/documents/cattle/aBcDeFgHiJk12345')));
});

test('QR Audit: Zero Hosting redirects, direct HTTPS public profile URL per cow ID, and distinct profile routing', () => {
  const firebaseJsonPath = path.resolve(__dirname, '..', 'firebase.json');
  const config = JSON.parse(fs.readFileSync(firebaseJsonPath, 'utf8'));
  assert.ok(!config.hosting.redirects || config.hosting.redirects.length === 0, 'Hosting must not add extra redirects on /cattle/*');
  assert.equal(config.hosting.trailingSlash, undefined, 'No trailingSlash redirect should be configured');

  const route625 = app.resolveRoute('/cattle/JBGS-G-625', '');
  const route357 = app.resolveRoute('/cattle/JBGS-G-357', '');
  assert.deepEqual(route625, { view: 'cattle', animalCode: 'JBGS-G-625', cattleId: 'JBGS-G-625' });
  assert.deepEqual(route357, { view: 'cattle', animalCode: 'JBGS-G-357', cattleId: 'JBGS-G-357' });

  const card625 = app.parsePublicCattleDocument({
    fields: {
      animalCode: { stringValue: 'JBGS-G-625' },
      name: { stringValue: 'नंदिनी' },
      publicApproved: { booleanValue: true }
    }
  });
  assert.ok(card625);
  assert.equal(card625.qrUrl, 'https://gen-lang-client-0821187064.web.app/cattle/JBGS-G-625');
  assert.equal(app.buildFirestoreDocumentUrl('JBGS-G-625').endsWith('/publicCattleCards/JBGS-G-625'), true);
});

test('Web App Check: Enforces reCAPTCHA Enterprise in production, restricts debug token strictly to localhost, and attaches X-Firebase-AppCheck header', async () => {
  assert.equal(app.WEB_APP_CHECK_CONFIG.enforceInProduction, true);
  assert.equal(app.WEB_APP_CHECK_CONFIG.provider, 'recaptcha-enterprise');
  assert.equal(app.WEB_APP_CHECK_CONFIG.isTokenAutoRefreshEnabled, true);
  assert.equal(app.WEB_APP_CHECK_CONFIG.headerName, 'X-Firebase-AppCheck');
  assert.equal(app.isLocalhostHostname('localhost'), true);
  assert.equal(app.isLocalhostHostname('127.0.0.1'), true);
  assert.equal(app.isLocalhostHostname('gen-lang-client-0821187064.web.app'), false);

  const validJwt = 'eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ3ZWIifQ.signature1234567890';
  const refreshedJwt = 'eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ3ZWIyIn0.freshsig1234567890';

  // Mock Firebase Web App Check SDK initialization
  let capturedProviderKey = null;
  let capturedAutoRefresh = null;
  const fakeSdk = {
    app: { name: '[DEFAULT]' },
    ReCaptchaEnterpriseProvider: function (siteKey) {
      capturedProviderKey = siteKey;
      this.siteKey = siteKey;
    },
    initializeAppCheck: function (_app, opts) {
      capturedAutoRefresh = opts.isTokenAutoRefreshEnabled;
      return { app: _app, provider: opts.provider };
    },
    getToken: async function (_inst, forceRefresh) {
      return { token: forceRefresh ? refreshedJwt : validJwt };
    }
  };

  const initRes = app.initWebAppCheck(fakeSdk, { recaptchaSiteKey: '6LcTestWebEnterpriseKey' }, 'gen-lang-client-0821187064.web.app');
  assert.equal(initRes.initialized, true);
  assert.equal(initRes.provider, 'recaptcha-enterprise');
  assert.equal(capturedProviderKey, '6LcTestWebEnterpriseKey');
  assert.equal(capturedAutoRefresh, true);

  // Firestore fetch attaches X-Firebase-AppCheck header and auto-retries once on HTTP 401 with refreshed token
  const seenTokens = [];
  const mockFetch401Then200 = async (_url, opts) => {
    seenTokens.push(opts.headers['X-Firebase-AppCheck']);
    if (seenTokens.length === 1) {
      return { ok: false, status: 401 };
    }
    return {
      ok: true,
      status: 200,
      json: async () => ({
        fields: {
          animalCode: { stringValue: 'JBGS-G-357' },
          name: { stringValue: 'लक्ष्मी' },
          publicApproved: { booleanValue: true }
        }
      })
    };
  };

  const res = await app.fetchCattleRecordFromFirestore('JBGS-G-357', mockFetch401Then200);
  assert.equal(res.status, 'ok');
  assert.equal(res.card.name, 'लक्ष्मी');
  assert.deepEqual(seenTokens, [validJwt, refreshedJwt]);

  // Reset webAppCheck state cleanly for subsequent tests
  app.initWebAppCheck(null, null, 'localhost');
});

test('Web AI Security: Blocks direct client Gemini API keys, enforces X-Firebase-AppCheck on server-side endpoint, and parses Grounding URLs + Date + Fallback Model', async () => {
  const validJwt = 'eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ3ZWIifQ.signature1234567890';
  const refreshedJwt = 'eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ3ZWIyIn0.freshsig1234567890';

  // 1. Source files in hosting/ MUST NEVER embed a Gemini API key or direct generativelanguage.googleapis.com call
  const appJsSrc = fs.readFileSync(path.resolve(__dirname, 'app.js'), 'utf8');
  const indexHtmlSrc = fs.readFileSync(path.resolve(__dirname, 'index.html'), 'utf8');
  assert.equal(/AIza[0-9A-Za-z_-]{20,}/.test(appJsSrc), false, 'hosting/app.js must not hardcode any Google API key');
  assert.equal(/AIza[0-9A-Za-z_-]{20,}/.test(indexHtmlSrc), false, 'hosting/index.html must not hardcode any Google API key');
  assert.ok(indexHtmlSrc.includes('name="firebase-appcheck-mode" content="recaptcha-enterprise"'));

  // 2. Direct Gemini API URL with client key is strictly blocked
  const blockedRes = await app.requestServerSideVetAdvice(
    'https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent?key=FAKE',
    { prompt: 'test' },
    async () => { throw new Error('Should never fetch'); },
    { appCheckToken: validJwt }
  );
  assert.equal(blockedRes.ok, false);
  assert.equal(blockedRes.error, 'client_side_api_key_forbidden');

  // 3. Missing App Check token returns clean 401 without calling server
  const missingTokenRes = await app.requestServerSideVetAdvice(
    '/api/vet-assistant',
    { prompt: 'gay ko bukhar hai' },
    async () => { throw new Error('Should not call without token'); },
    { getToken: async () => null }
  );
  assert.equal(missingTokenRes.ok, false);
  assert.equal(missingTokenRes.status, 401);
  assert.equal(missingTokenRes.error, 'missing_app_check_token');

  // 4. Server-side endpoint 401 -> refreshes App Check token -> succeeds with grounded sources, date, and fallback model
  const aiHeadersSeen = [];
  const mockAiFetch = async (_url, opts) => {
    aiHeadersSeen.push(opts.headers['X-Firebase-AppCheck']);
    if (aiHeadersSeen.length === 1) {
      return { ok: false, status: 401 };
    }
    return {
      ok: true,
      status: 200,
      json: async () => ({
        text: '1. संभावित समस्या: हल्का बुखार\n3. खतरे का स्तर: सावधानी',
        modelUsed: 'gemini-3.5-flash-lite',
        usedFallbackModel: true,
        usedGoogleSearch: true,
        retrievedDate: '2026-11-28',
        sources: [
          { title: 'DAHD Advisory', url: 'https://dahd.nic.in/animal-health', retrievedDate: '2026-11-28' },
          { title: 'Unsafe Link', url: 'javascript:alert(1)' }
        ]
      })
    };
  };

  const aiRes = await app.requestServerSideVetAdvice(
    '/api/vet-assistant',
    { prompt: 'gay ko bukhar hai', animalCode: 'JBGS-G-357' },
    mockAiFetch,
    { getToken: async (force) => (force ? refreshedJwt : validJwt) }
  );
  assert.equal(aiRes.ok, true);
  assert.equal(aiRes.modelUsed, 'gemini-3.5-flash-lite');
  assert.equal(aiRes.usedFallbackModel, true);
  assert.equal(aiRes.usedGoogleSearch, true);
  assert.equal(aiRes.sources.length, 1);
  assert.equal(aiRes.sources[0].url, 'https://dahd.nic.in/animal-health');
  assert.equal(aiRes.sources[0].domain, 'dahd.nic.in');
  assert.equal(aiRes.sources[0].retrievedDate, '2026-11-28');
  assert.deepEqual(aiHeadersSeen, [validJwt, refreshedJwt]);

  // 5. Distinct HTTP error classification (403, 404, 429, 500, Network) and honest usedGoogleSearch=false when sources empty
  const cases = [
    { status: 403, expectedError: 'permission_or_app_check_denied', expectedSnippet: 'HTTP 403' },
    { status: 404, expectedError: 'endpoint_or_model_not_found', expectedSnippet: 'HTTP 404' },
    { status: 429, expectedError: 'quota_rate_limit', expectedSnippet: 'HTTP 429' },
    { status: 500, expectedError: 'backend_server_error', expectedSnippet: 'HTTP 500' }
  ];
  for (const c of cases) {
    const r = await app.requestServerSideVetAdvice(
      '/api/vet-assistant',
      { prompt: 'test' },
      async () => ({ ok: false, status: c.status }),
      { appCheckToken: validJwt }
    );
    assert.equal(r.ok, false);
    assert.equal(r.status, c.status);
    assert.equal(r.error, c.expectedError);
    assert.ok(r.messageHi.includes(c.expectedSnippet));
  }

  const netRes = await app.requestServerSideVetAdvice(
    '/api/vet-assistant',
    { prompt: 'test' },
    async () => { throw new Error('ECONNREFUSED'); },
    { appCheckToken: validJwt }
  );
  assert.equal(netRes.ok, false);
  assert.equal(netRes.error, 'network_error');
  assert.ok(netRes.messageHi.includes('Network Error'));

  const ungroundedWebRes = await app.requestServerSideVetAdvice(
    '/api/vet-assistant',
    { prompt: 'test' },
    async () => ({
      ok: true,
      status: 200,
      json: async () => ({
        text: 'सामान्य मार्गदर्शन',
        usedGoogleSearch: true,
        sources: []
      })
    }),
    { appCheckToken: validJwt }
  );
  assert.equal(ungroundedWebRes.ok, true);
  assert.equal(ungroundedWebRes.usedGoogleSearch, false, 'Must NEVER falsely claim Google Search succeeded when 0 sources exist');
});

test('Phase 1 Online Donation: Routing (/donate), presets, anonymous masking, UPI URI, and strict VERIFIED_SUCCESS receipt gating', async () => {
  // 1. /donate routing without breaking /cattle/* or /unknown-page
  assert.deepEqual(app.resolveRoute('/donate', ''), { view: 'donate', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/donate/', ''), { view: 'donate', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/cattle/JBGS-G-357', ''), { view: 'cattle', animalCode: 'JBGS-G-357', cattleId: 'JBGS-G-357' });
  assert.deepEqual(app.resolveRoute('/unknown-page', ''), { view: 'not_found', animalCode: null, cattleId: null });

  // 2. Preset amounts & validation
  assert.deepEqual(Array.from(app.DONATION_PRESET_AMOUNTS), [51, 101, 251, 501, 1100, 2100]);
  assert.ok(app.validateWebDonationForm({ amountInr: 0, donorName: 'राम', paymentMode: 'UPI', paymentProviderRef: 'UTR1' }, 'hi'));
  assert.ok(app.validateWebDonationForm({ amountInr: 501, donorName: '', anonymous: false, paymentMode: 'UPI', paymentProviderRef: 'UTR1' }, 'hi'));
  assert.equal(
    app.validateWebDonationForm({ amountInr: 501, donorName: '', anonymous: true, paymentMode: 'UPI', paymentProviderRef: 'UTR42' }, 'hi'),
    null
  );
  assert.ok(
    app.validateWebDonationForm({ amountInr: 501, donorName: 'राम', anonymous: false, paymentMode: 'UPI', paymentProviderRef: '' }, 'hi'),
    'Static UPI submission must require UTR / ref note'
  );

  // 3. UPI URI builder rejects blank/invalid VPA and encodes valid VPA
  assert.equal(app.buildWebUpiUri('', 'Gosala', 501, 'GAU_SEVA'), '');
  const upiUri = app.buildWebUpiUri('jaybhole@upi', 'Jay Bhole Gosala', 1100, 'GREEN_FODDER');
  assert.ok(upiUri.startsWith('upi://pay?pa=jaybhole%40upi'));
  assert.ok(upiUri.includes('am=1100'));
  assert.ok(upiUri.includes('cu=INR'));

  // 4. Receipt gating: PENDING_VERIFICATION, FAILED, REFUNDED MUST NEVER unlock receipt or WhatsApp share
  for (const blockedStatus of ['PENDING_VERIFICATION', 'FAILED', 'REFUNDED', '']) {
    const blockedDon = {
      receiptNumber: 'JBGS-RCPT-1001',
      donorName: 'मोहन',
      amountInr: 501,
      paymentStatus: blockedStatus
    };
    assert.equal(app.isWebDonationReceiptUnlocked(blockedDon), false);
    assert.equal(app.buildDonationReceiptWhatsAppUrl(blockedDon, 'hi'), null);
  }

  // Verified anonymous donation masks donor name
  const verifiedAnon = {
    receiptNumber: 'JBGS-RCPT-9009',
    donorName: 'अमित शर्मा',
    anonymous: true,
    amountInr: 2100,
    purpose: 'GAU_SEVA',
    paymentId: 'pay_verified123',
    dateStr: '2026-12-01',
    paymentStatus: 'VERIFIED_SUCCESS'
  };
  assert.equal(app.isWebDonationReceiptUnlocked(verifiedAnon), true);
  assert.equal(app.formatWebDonationDonorName(verifiedAnon, 'hi'), 'गुप्त दाता');
  assert.equal(app.formatWebDonationDonorName(verifiedAnon, 'en'), 'Anonymous Donor');
  const waUrl = app.buildDonationReceiptWhatsAppUrl(verifiedAnon, 'hi');
  assert.ok(waUrl && waUrl.startsWith('https://wa.me/?text='));
  const decodedWa = decodeURIComponent(waUrl);
  assert.ok(decodedWa.includes('गुप्त दाता'));
  assert.equal(decodedWa.includes('अमित शर्मा'), false, 'Anonymous donor real name must never leak in WhatsApp receipt');
  assert.ok(decodedWa.includes('pay_verified123'));

  // 5. Public payment_config parser reads non-secret fields cleanly (including Bank Details, QR URL & paymentsEnabled)
  const parsedCfg = app.parsePublicPaymentConfigDoc({
    fields: {
      paymentsEnabled: { booleanValue: true },
      upiVpa: { stringValue: 'jbgs@sbi' },
      upiPayeeName: { stringValue: 'Jay Bhole Gosala Samiti' },
      upiQrImageUrl: { stringValue: 'https://firebasestorage.googleapis.com/v0/b/gen-lang-client-0821187064.firebasestorage.app/o/payment_qr%2Fupi_qr_1.jpg?alt=media' },
      bankAccountHolderName: { stringValue: 'Jay Bhole Gosala Samiti' },
      bankName: { stringValue: 'State Bank of India' },
      bankAccountNumber: { stringValue: '123456789012' },
      bankIfscCode: { stringValue: 'sbin0001234' },
      bankBranch: { stringValue: 'Porsa' },
      razorpayEnabled: { booleanValue: true },
      razorpayKeyId: { stringValue: 'rzp_live_123456' }
    }
  });
  assert.equal(parsedCfg.paymentsEnabled, true);
  assert.equal(parsedCfg.upiVpa, 'jbgs@sbi');
  assert.ok(parsedCfg.upiQrImageUrl.startsWith('https://'));
  assert.equal(parsedCfg.bankAccountHolderName, 'Jay Bhole Gosala Samiti');
  assert.equal(parsedCfg.bankName, 'State Bank of India');
  assert.equal(parsedCfg.bankAccountNumber, '123456789012');
  assert.equal(parsedCfg.bankIfscCode, 'SBIN0001234');
  assert.equal(parsedCfg.bankBranch, 'Porsa');
  assert.equal(parsedCfg.razorpayEnabled, true);
  assert.equal(parsedCfg.razorpayKeyId, 'rzp_live_123456');
  assert.equal(app.hasWebOfficialUpiOrQr(parsedCfg), true);
  assert.equal(app.hasWebAnyBankInfo(parsedCfg), true);
  assert.equal(app.isWebRazorpayConfigured(parsedCfg), true);
  assert.equal(app.isWebRazorpayConfigured(app.parsePublicPaymentConfigDoc(null)), false);
  assert.equal(app.isWebRazorpayConfigured({ razorpayEnabled: false, razorpayKeyId: 'rzp_live_123456' }), false);
  assert.equal(app.isWebRazorpayConfigured({ paymentsEnabled: false, razorpayEnabled: true, razorpayKeyId: 'rzp_live_123456' }), false);
  assert.equal(app.isWebRazorpayConfigured({ razorpayEnabled: true, razorpayKeyId: '' }), false);

  const pausedCfg = app.parsePublicPaymentConfigDoc({
    fields: {
      paymentsEnabled: { booleanValue: false },
      upiVpa: { stringValue: 'jbgs@sbi' },
      razorpayEnabled: { booleanValue: true },
      razorpayKeyId: { stringValue: 'rzp_test_123456' }
    }
  });
  assert.equal(pausedCfg.paymentsEnabled, false);
  assert.equal(app.isWebRazorpayConfigured(pausedCfg), false);

  // Reject unsafe non-HTTPS QR URL schemes cleanly and resolve payment_qr storage path fallback
  const unsafeQrCfg = app.parsePublicPaymentConfigDoc({
    fields: {
      upiQrImageUrl: { stringValue: 'content://media/external/images/1' }
    }
  });
  assert.equal(unsafeQrCfg.upiQrImageUrl, '');

  const storagePathFallbackCfg = app.parsePublicPaymentConfigDoc({
    fields: {
      upiVpa: { stringValue: 'jbgs@sbi' },
      upiQrImageUrl: { stringValue: '' },
      upiQrStoragePath: { stringValue: 'payment_qr/upi_qr_999.png' }
    }
  });
  assert.ok(storagePathFallbackCfg.upiQrImageUrl.includes('payment_qr%2Fupi_qr_999.png'));

  // 6. hosting/index.html contains all /donate DOM anchors and zero Razorpay secrets
  const html = fs.readFileSync(path.resolve(__dirname, 'index.html'), 'utf8');
  const appJs = fs.readFileSync(path.resolve(__dirname, 'app.js'), 'utf8');
  for (const id of [
    'navDonateBtn',
    'homeDonateCtaBtn',
    'donateSection',
    'donPaymentsPausedBox',
    'donPresetGrid',
    'donAmountInput',
    'donAnonymousCheckbox',
    'donCopyUpiBtn',
    'donUploadedQrImg',
    'donUpiQrCanvas',
    'donQrDownloadBtn',
    'donQrShareBtn',
    'donBankDetailsBox',
    'donBankAccVal',
    'donBankIfscVal',
    'donPendingCard',
    'donReceiptCard',
    'rcptWhatsappBtn'
  ]) {
    assert.ok(html.includes(`id="${id}"`), `Expected hosting/index.html to include id="${id}"`);
  }
  assert.equal(/rzp_live_[A-Za-z0-9]{10,}|RAZORPAY_KEY_SECRET/.test(appJs), false);
});

test('Web Donation Checkout & Auth/AppCheck Banner: supports tr ref, auth states, Razorpay options & verification', async () => {
  // 1. UPI tr transaction reference appended & placeholder refs blocked
  const upiWithTr = app.buildWebUpiUri('jbgs@sbi', 'Jay Bhole Gosala', 501, 'GAU_SEVA', 'JBGS998877');
  assert.ok(upiWithTr.includes('&tr=JBGS998877'));
  assert.ok(
    app.validateWebDonationForm({ amountInr: 501, donorName: 'राम', paymentMode: 'UPI', paymentProviderRef: 'MANUAL_PENDING' }, 'hi'),
    'Placeholder UTR must be rejected'
  );

  // 2. Auth + App Check banner state variations
  const signedOutBanner = app.buildDonateAuthAndAppCheckBannerState(null, { initialized: false }, 'hi');
  assert.equal(signedOutBanner.signedIn, false);
  assert.equal(signedOutBanner.showSignInBtn, true);
  assert.equal(signedOutBanner.showSignOutBtn, false);

  const warnBanner = app.buildDonateAuthAndAppCheckBannerState(
    { uid: 'u1', email: 'bhakt@example.com' },
    { initialized: false, lastError: 'missing_web_recaptcha_site_key' },
    'en'
  );
  assert.equal(warnBanner.signedIn, true);
  assert.equal(warnBanner.appCheckReady, false);
  assert.equal(warnBanner.tone, 'warn');
  assert.equal(warnBanner.showSignOutBtn, true);

  const readyBanner = app.buildDonateAuthAndAppCheckBannerState(
    { uid: 'u1', email: 'bhakt@example.com' },
    { initialized: true },
    'hi'
  );
  assert.equal(readyBanner.signedIn, true);
  assert.equal(readyBanner.appCheckReady, true);
  assert.equal(readyBanner.tone, 'ready');

  // 3. Razorpay Checkout options builder
  const rzpOpts = app.buildRazorpayCheckoutOptions({
    orderData: { orderId: 'order_123', razorpayKeyId: 'rzp_test_key123', amountPaise: 50100 },
    donor: { donorName: 'मोहन', donorPhone: '9876543210', donorEmail: 'm@example.com' },
    purpose: 'GREEN_FODDER'
  });
  assert.equal(rzpOpts.key, 'rzp_test_key123');
  assert.equal(rzpOpts.order_id, 'order_123');
  assert.equal(rzpOpts.amount, 50100);
  assert.equal(rzpOpts.currency, 'INR');

  // 4. Web verification attaches Authorization + X-Firebase-AppCheck headers and handles VERIFIED_SUCCESS
  let capturedAuth = '';
  let capturedAc = '';
  const verifyRes = await app.verifyWebRazorpayPayment(
    { donationId: 'don_1', orderId: 'order_123', paymentId: 'pay_123', signature: 'sig_abc' },
    'https://us-central1-gen-lang-client-0821187064.cloudfunctions.net',
    async (_url, opts) => {
      capturedAuth = opts.headers.Authorization;
      capturedAc = opts.headers['X-Firebase-AppCheck'];
      return {
        ok: true,
        status: 200,
        json: async () => ({
          ok: true,
          verified: true,
          paymentStatus: 'VERIFIED_SUCCESS',
          receiptNumber: 'JBGS-DON-11'
        })
      };
    },
    {
      idToken: 'firebase-id-tok',
      appCheckToken: 'eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJhYyJ9.sig1234567890'
    }
  );
  assert.equal(verifyRes.ok, true);
  assert.equal(capturedAuth, 'Bearer firebase-id-tok');
  assert.ok(capturedAc.startsWith('eyJ'));
  assert.equal(verifyRes.data.paymentStatus, 'VERIFIED_SUCCESS');
});

