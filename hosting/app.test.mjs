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

test('Online Donation v2 Web: ₹1,001 UI preset, optional name, Dynamic QR DOM, status check & cancellation', async () => {
  // 1. UI presets include 1001 & optional donor name validation
  assert.deepEqual(Array.from(app.DONATION_UI_PRESET_AMOUNTS), [51, 101, 251, 501, 1001, 1100, 2100]);
  assert.equal(
    app.validateWebDonationForm(
      { amountInr: 1001, donorName: '', donorPhone: '', anonymous: false, paymentMode: 'RAZORPAY' },
      'hi',
      { requireDonorName: false }
    ),
    null
  );
  assert.ok(
    app.validateWebDonationForm(
      { amountInr: 1001, donorName: 'A', anonymous: false, paymentMode: 'RAZORPAY' },
      'en',
      { requireDonorName: false }
    )
  );

  // 2. CANCELLED status never unlocks receipt or WhatsApp share
  assert.equal(app.isWebDonationReceiptUnlocked({ paymentStatus: 'CANCELLED', receiptNumber: 'JBGS-1' }), false);
  assert.equal(app.buildDonationReceiptWhatsAppUrl({ paymentStatus: 'CANCELLED', receiptNumber: 'JBGS-1' }, 'hi'), null);

  // 3. checkDonationPaymentStatus attaches Authorization & AppCheck headers and handles VERIFIED_SUCCESS
  let statusUrlCalled = '';
  let statusAuth = '';
  let statusAc = '';
  const statusRes = await app.checkWebDonationStatus(
    'don_v2_9',
    'https://us-central1-gen-lang-client-0821187064.cloudfunctions.net',
    async (url, opts) => {
      statusUrlCalled = url;
      statusAuth = opts.headers.Authorization;
      statusAc = opts.headers['X-Firebase-AppCheck'];
      return {
        ok: true,
        status: 200,
        json: async () => ({
          ok: true,
          verified: true,
          paymentStatus: 'VERIFIED_SUCCESS',
          receiptNumber: 'JBGS-DON-909',
          paymentId: 'pay_909'
        })
      };
    },
    {
      idToken: 'web-id-tok-2',
      appCheckToken: 'eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJhYzIifQ.sig9876543210'
    }
  );
  assert.ok(statusUrlCalled.endsWith('/checkDonationPaymentStatus'));
  assert.equal(statusAuth, 'Bearer web-id-tok-2');
  assert.ok(statusAc.startsWith('eyJ'));
  assert.equal(statusRes.ok, true);
  assert.equal(statusRes.data.paymentStatus, 'VERIFIED_SUCCESS');

  // 4. Cancelled payment via verifyWebRazorpayPayment returns ok=false cleanly
  const cancelRes = await app.verifyWebRazorpayPayment(
    { donationId: 'don_v2_9', orderId: 'order_v2_9', paymentCancelled: true, failureReason: 'Cancelled by donor' },
    'https://us-central1-gen-lang-client-0821187064.cloudfunctions.net',
    async () => ({
      ok: true,
      status: 200,
      json: async () => ({ ok: false, verified: false, paymentStatus: 'CANCELLED' })
    }),
    { idToken: 'web-id-tok-2' }
  );
  assert.equal(cancelRes.ok, false);
  assert.equal(cancelRes.data.paymentStatus, 'CANCELLED');

  // 5. DOM anchors for ₹1,001 preset, SHED_MAINTENANCE, GENERAL, Dynamic QR & Confirmation Modal exist cleanly and zero secrets leak
  const html = fs.readFileSync(path.resolve(__dirname, 'index.html'), 'utf8');
  const appJs = fs.readFileSync(path.resolve(__dirname, 'app.js'), 'utf8');
  assert.ok(html.includes('data-amount="1001"'));
  assert.ok(html.includes('value="SHED_MAINTENANCE"'));
  assert.ok(html.includes('value="GENERAL"'));
  for (const id of [
    'donDynamicQrWrap',
    'donDynamicQrImg',
    'donGatewayActionRow',
    'donCheckStatusBtn',
    'donCancelOrderBtn',
    'donConfirmModal',
    'donConfirmSummary',
    'donConfirmProceedBtn',
    'donConfirmBackBtn'
  ]) {
    assert.ok(html.includes(`id="${id}"`), `Expected hosting/index.html to contain id="${id}"`);
  }
  assert.equal(/RAZORPAY_WEBHOOK_SECRET|RAZORPAY_KEY_SECRET/.test(appJs), false);
});

test('Editable UPI System: Kotak 811 initial defaults, live Admin override, QR removal & rules audit', async () => {
  // 1. Initial Kotak 811 defaults apply when Firestore payment_config/public is uninitialized/missing
  const initCfg = app.parsePublicPaymentConfigDoc(null);
  assert.equal(initCfg.paymentsEnabled, true);
  assert.equal(initCfg.upiVpa, '7016349563@kotakbank');
  assert.equal(initCfg.upiPayeeName, 'Lovkush Singh Baghel');
  assert.equal(app.isInitialKotakWebDefault(initCfg), true);
  assert.equal(app.hasWebOfficialUpiOrQr(initCfg), true);

  const fetchedInit = await app.fetchPublicPaymentConfigFromFirestore(async () => ({
    ok: false,
    status: 404,
    json: async () => ({})
  }));
  assert.equal(fetchedInit.upiVpa, '7016349563@kotakbank');
  assert.equal(fetchedInit.upiPayeeName, 'Lovkush Singh Baghel');
  assert.equal(app.isInitialKotakWebDefault(fetchedInit), true);

  // Bundled initial Kotak 811 QR PNG exists on disk inside /hosting/assets/
  const kotakAssetPath = path.resolve(__dirname, 'assets', 'kotak-811-initial-qr.png');
  assert.ok(fs.existsSync(kotakAssetPath), 'Expected /hosting/assets/kotak-811-initial-qr.png to exist');
  assert.ok(fs.statSync(kotakAssetPath).size > 5000, 'Expected valid PNG size for Kotak 811 QR');

  // 2. Live Admin update (new uploaded QR + new UPI ID) immediately overrides Kotak defaults on Web
  const adminUpdatedDoc = {
    fields: {
      paymentsEnabled: { booleanValue: true },
      upiVpa: { stringValue: 'jaybhole@sbi' },
      upiPayeeName: { stringValue: 'Jay Bhole Gosala Trust' },
      upiQrImageUrl: { stringValue: 'https://firebasestorage.googleapis.com/v0/b/gen-lang-client-0821187064.firebasestorage.app/o/payment_qr%2Fqr_v2.png?alt=media' },
      updatedBy: { stringValue: 'admin_uid_1' }
    }
  };
  const liveUpdated = await app.fetchPublicPaymentConfigFromFirestore(async () => ({
    ok: true,
    status: 200,
    json: async () => adminUpdatedDoc
  }));
  assert.equal(liveUpdated.upiVpa, 'jaybhole@sbi');
  assert.equal(liveUpdated.upiPayeeName, 'Jay Bhole Gosala Trust');
  assert.equal(app.isInitialKotakWebDefault(liveUpdated), false);

  // 3. Removing old uploaded QR while keeping new VPA clears image cleanly
  const removedQrCfg = app.parsePublicPaymentConfigDoc({
    fields: {
      paymentsEnabled: { booleanValue: true },
      upiVpa: { stringValue: 'jaybhole@sbi' },
      upiPayeeName: { stringValue: 'Jay Bhole Gosala Trust' },
      upiQrImageUrl: { stringValue: '' },
      updatedBy: { stringValue: 'admin_uid_1' }
    }
  });
  assert.equal(removedQrCfg.upiQrImageUrl, '');
  assert.equal(app.isInitialKotakWebDefault(removedQrCfg), false);
  assert.equal(app.hasWebOfficialUpiOrQr(removedQrCfg), true);

  // 4. Verify Firestore & Storage Security Rules strictly guard payment_config & payment_qr to Admin only
  const fsRules = fs.readFileSync(path.resolve(__dirname, '..', 'firestore.rules'), 'utf8');
  const stRules = fs.readFileSync(path.resolve(__dirname, '..', 'storage.rules'), 'utf8');
  assert.ok(fsRules.includes("match /payment_config/{docId}"));
  assert.ok(fsRules.includes("allow create, update: if isAdmin() && docId == 'public' && isValidPaymentConfig(incoming());"));
  assert.ok(stRules.includes("match /payment_qr/{fileName}"));
  assert.ok(stRules.includes("allow create, update: if isAdminInDb() && isValidImageUpload();"));
  assert.ok(stRules.includes("allow delete: if isAdminInDb();"));
});

test('Real Web DOM UI journey: /donate displays Kotak 811 QR, reflects live Admin QR/UPI edits, handles ₹1 custom amount & Razorpay Test Mode checkout', async () => {
  const vm = await import('node:vm');
  const html = fs.readFileSync(path.resolve(__dirname, 'index.html'), 'utf8');
  const qrJsCode = fs.readFileSync(path.resolve(__dirname, 'qrcode.js'), 'utf8');
  const appJsCode = fs.readFileSync(path.resolve(__dirname, 'app.js'), 'utf8');

  // Collect every element ID declared in hosting/index.html into lightweight interactive DOM nodes
  const elements = new Map();
  function makeClassList() {
    const set = new Set();
    return {
      add: (...cls) => cls.forEach((c) => set.add(c)),
      remove: (...cls) => cls.forEach((c) => set.delete(c)),
      toggle: (c, force) => {
        if (force === undefined) {
          if (set.has(c)) { set.delete(c); return false; }
          set.add(c); return true;
        }
        if (force) { set.add(c); return true; }
        set.delete(c); return false;
      },
      contains: (c) => set.has(c)
    };
  }
  function makeNode(id, tagName = 'div') {
    const listeners = {};
    const attrs = {};
    const node = {
      id,
      tagName: tagName.toUpperCase(),
      value: id === 'donAmountInput' ? '501' : id === 'donPurposeSelect' ? 'GAU_SEVA' : '',
      checked: false,
      disabled: false,
      href: '#',
      textContent: '',
      classList: makeClassList(),
      children: [],
      appendChild(c) { this.children.push(c); return c; },
      removeChild(c) { this.children = this.children.filter((x) => x !== c); },
      get firstChild() { return this.children[0] || null; },
      setAttribute(k, v) { attrs[k] = String(v); if (k === 'src') this.src = String(v); },
      getAttribute(k) { return attrs[k] !== undefined ? attrs[k] : (k === 'src' ? (this.src || null) : null); },
      addEventListener(type, fn) { (listeners[type] ||= []).push(fn); },
      dispatchEvent(evt) {
        const e = Object.assign({ preventDefault() {}, target: node }, evt);
        for (const fn of listeners[evt.type] || []) fn(e);
      },
      focus() {},
      click() {},
      closest() { return null; },
      querySelectorAll() { return []; },
      getContext() {
        return {
          fillStyle: '',
          fillRect() {}
        };
      },
      toDataURL() { return 'data:image/png;base64,iVBORw0KGgo='; }
    };
    return node;
  }

  for (const m of html.matchAll(/<([a-zA-Z0-9]+)[^>]*\bid="([^"]+)"/g)) {
    elements.set(m[2], makeNode(m[2], m[1]));
  }
  // Preset amount buttons inside #donPresetGrid
  const presetNodes = [];
  for (const m of html.matchAll(/class="amount-chip([^"]*)"\s+data-amount="(\d+)"/g)) {
    const pNode = makeNode('preset_' + m[2], 'button');
    pNode.setAttribute('data-amount', m[2]);
    if (m[1].includes('active')) pNode.classList.add('active');
    presetNodes.push(pNode);
  }
  const presetGrid = elements.get('donPresetGrid');
  presetGrid.querySelectorAll = () => presetNodes;

  // Allow window.Razorpay Test Mode mock during ₹1 test checkout
  let rzpOpenedOptions = null;
  let rzpHandlers = {};
  const createdScripts = [];
  const docListeners = {};

  const fakeDocument = {
    documentElement: { lang: 'hi' },
    head: { appendChild() {} },
    body: { classList: makeClassList() },
    title: '',
    getElementById: (id) => elements.get(id) || null,
    createElement: (tag) => {
      if (tag === 'script') {
        const sc = {
          async: false,
          src: '',
          onload: null,
          onerror: null
        };
        createdScripts.push(sc);
        setTimeout(() => { if (typeof sc.onload === 'function') sc.onload(); }, 0);
        return sc;
      }
      return makeNode('dyn_' + tag, tag);
    },
    addEventListener: (t, fn) => { (docListeners[t] ||= []).push(fn); }
  };

  let activeFsConfigDoc = null;
  const fetchCalls = [];
  const fakeFetch = async (url, opts) => {
    fetchCalls.push({ url: String(url), opts });
    if (String(url).includes('/payment_config/public')) {
      if (!activeFsConfigDoc) return { ok: false, status: 404, json: async () => ({}) };
      return { ok: true, status: 200, json: async () => activeFsConfigDoc };
    }
    if (String(url).endsWith('/createDonationOrder')) {
      return {
        ok: true,
        status: 200,
        json: async () => ({
          ok: true,
          donationId: 'web_don_1inr',
          orderId: 'order_web_1inr',
          receiptNumber: 'JBGS-WEB-1',
          amountPaise: 100,
          razorpayKeyId: 'rzp_test_WebUi001'
        })
      };
    }
    if (String(url).endsWith('/verifyDonationPayment')) {
      return {
        ok: true,
        status: 200,
        json: async () => ({
          ok: true,
          verified: true,
          paymentStatus: 'VERIFIED_SUCCESS',
          receiptNumber: 'JBGS-WEB-1'
        })
      };
    }
    return { ok: false, status: 404, json: async () => ({}) };
  };

  const winListeners = {};
  const sandbox = {
    console,
    setTimeout,
    clearTimeout,
    URL,
    Blob: class {},
    window: null,
    document: fakeDocument,
    fetch: fakeFetch,
    navigator: {
      onLine: true,
      clipboard: { writeText: async () => {} }
    },
    history: { pushState() {}, replaceState() {} },
    addEventListener(type, fn) { (winListeners[type] ||= []).push(fn); },
    location: { pathname: '/donate', search: '', href: 'https://gen-lang-client-0821187064.web.app/donate' },
    encodeURIComponent,
    decodeURIComponent
  };
  sandbox.window = sandbox;
  sandbox.globalThis = sandbox;
  sandbox.Razorpay = function (opts) {
    rzpOpenedOptions = opts;
    return {
      on(evtName, cb) { rzpHandlers[evtName] = cb; },
      open() {}
    };
  };

  vm.createContext(sandbox);
  vm.runInContext(qrJsCode, sandbox);
  vm.runInContext(appJsCode, sandbox);
  for (const fn of docListeners.DOMContentLoaded || []) await fn();
  await new Promise((r) => setTimeout(r, 20));

  // 1. Web /donate initially renders Kotak 811 UPI ID & initial Kotak 811 QR image
  assert.equal(elements.get('donateSection').classList.contains('hidden'), false);
  assert.ok(elements.get('donUpiIdDisplay').textContent.includes('7016349563@kotakbank'));
  assert.ok(elements.get('donUpiIdDisplay').textContent.includes('Lovkush Singh Baghel'));
  assert.equal(elements.get('donUploadedQrImg').getAttribute('src'), '/assets/kotak-811-initial-qr.png');
  assert.equal(elements.get('donUploadedQrWrap').classList.contains('hidden'), false);

  // 2. Admin saves a new QR & UPI ID on backend -> window focus auto-syncs /donate immediately without manual reload
  activeFsConfigDoc = {
    fields: {
      paymentsEnabled: { booleanValue: true },
      upiVpa: { stringValue: 'seva@kotakbank' },
      upiPayeeName: { stringValue: 'Jay Bhole Gau Trust' },
      upiQrImageUrl: { stringValue: 'https://firebasestorage.googleapis.com/v0/b/gen-lang-client/o/payment_qr%2Fnew_qr.png?alt=media' },
      razorpayEnabled: { booleanValue: false },
      razorpayKeyId: { stringValue: '' },
      updatedBy: { stringValue: 'admin_uid' }
    }
  };
  for (const fn of winListeners.focus || []) await fn();
  await new Promise((r) => setTimeout(r, 20));
  assert.ok(elements.get('donUpiIdDisplay').textContent.includes('seva@kotakbank'));
  assert.equal(
    elements.get('donUploadedQrImg').getAttribute('src'),
    'https://firebasestorage.googleapis.com/v0/b/gen-lang-client/o/payment_qr%2Fnew_qr.png?alt=media'
  );

  // 3. Default Razorpay disabled state before keys configured
  elements.get('donModeRazorpayBtn').dispatchEvent({ type: 'click' });
  assert.equal(elements.get('donSubmitBtn').disabled, true);
  assert.ok(elements.get('donRazorpayNotice').textContent.includes('Disabled') || elements.get('donRazorpayNotice').textContent.includes('बंद'));

  // 4. Test custom ₹1 input + Razorpay Test Mode enabled -> creates ₹1 order & unlocks receipt on verified callback
  elements.get('donAmountInput').value = '1';
  elements.get('donAmountInput').dispatchEvent({ type: 'input' });
  assert.equal(presetNodes.some((n) => n.classList.contains('active')), false);

  // Switch back to UPI briefly to verify ₹1 deep-link URI
  elements.get('donModeUpiBtn').dispatchEvent({ type: 'click' });
  assert.ok(elements.get('donUpiDeepLinkBtn').href.includes('am=1'));

  // Enable Razorpay Test Mode via live config doc
  activeFsConfigDoc = {
    fields: {
      paymentsEnabled: { booleanValue: true },
      upiVpa: { stringValue: 'seva@kotakbank' },
      upiPayeeName: { stringValue: 'Jay Bhole Gau Trust' },
      upiQrImageUrl: { stringValue: '' },
      razorpayEnabled: { booleanValue: true },
      razorpayKeyId: { stringValue: 'rzp_test_WebUi001' },
      updatedBy: { stringValue: 'admin_uid' }
    }
  };
  elements.get('navDonateBtn').dispatchEvent({ type: 'click' });
  await new Promise((r) => setTimeout(r, 20));
  elements.get('donModeRazorpayBtn').dispatchEvent({ type: 'click' });
  assert.equal(elements.get('donSubmitBtn').disabled, false);
  assert.ok(elements.get('donRazorpayNotice').textContent.includes('[Test'));

  // Submit ₹1 Razorpay form -> Confirm Modal opens -> Proceed -> Order + Verification -> Verified Receipt ₹1
  elements.get('webDonationForm').dispatchEvent({ type: 'submit' });
  assert.equal(elements.get('donConfirmModal').classList.contains('hidden'), false);
  elements.get('donConfirmProceedBtn').dispatchEvent({ type: 'click' });
  await new Promise((r) => setTimeout(r, 30));

  assert.ok(
    rzpOpenedOptions,
    'Expected Razorpay checkout to open; err=' +
      elements.get('donFormError').textContent +
      ' calls=' +
      JSON.stringify(fetchCalls.map((c) => c.url)) +
      ' scripts=' +
      createdScripts.length +
      ' statusBox=' +
      elements.get('donGatewayStatusBox').textContent
  );
  assert.equal(rzpOpenedOptions.amount, 100);
  assert.equal(rzpOpenedOptions.key, 'rzp_test_WebUi001');
  await rzpOpenedOptions.handler({
    razorpay_order_id: 'order_web_1inr',
    razorpay_payment_id: 'pay_web_1inr',
    razorpay_signature: 'sig_web_1inr'
  });
  await new Promise((r) => setTimeout(r, 20));
  assert.equal(elements.get('donReceiptCard').classList.contains('hidden'), false);
  assert.equal(elements.get('rcptValAmount').textContent, '₹1');
});

test('Bilingual Privacy Policy Page: routes, firebase.json rewrites, honest disclosures & DOM switch', async () => {
  // 1. Routing resolves /privacy-policy and /privacy cleanly without disturbing cattle/donate routes
  assert.deepEqual(app.resolveRoute('/privacy-policy', ''), { view: 'privacy', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/privacy-policy/', ''), { view: 'privacy', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/privacy', ''), { view: 'privacy', animalCode: null, cattleId: null });
  assert.equal(app.PRIVACY_POLICY_PATH, '/privacy-policy');

  // 2. firebase.json rewrites map /privacy-policy before wildcard **
  const fbJson = JSON.parse(fs.readFileSync(path.resolve(__dirname, '..', 'firebase.json'), 'utf8'));
  const rewrites = fbJson.hosting.rewrites;
  const privIdx = rewrites.findIndex((r) => r.source === '/privacy-policy' && r.destination === '/index.html');
  const wildIdx = rewrites.findIndex((r) => r.source === '**' && r.destination === '/index.html');
  assert.ok(privIdx >= 0, 'Expected /privacy-policy rewrite in firebase.json');
  assert.ok(rewrites.some((r) => r.source === '/privacy' && r.destination === '/index.html'));
  assert.ok(privIdx < wildIdx, '/privacy-policy rewrite must appear before ** catch-all');

  // 3. hosting/index.html contains Hindi & English privacy blocks, official contact & registration details, mailto/tel links, and zero placeholders
  const html = fs.readFileSync(path.resolve(__dirname, 'index.html'), 'utf8');
  for (const id of [
    'navPrivacyBtn',
    'homePrivacyLink',
    'privacySection',
    'privacyLangHiBtn',
    'privacyLangEnBtn',
    'privacyContentHi',
    'privacyContentEn',
    'privacyEmailLinkHi',
    'privacyPhoneLinkHi',
    'privacyEmailLinkEn',
    'privacyPhoneLinkEn'
  ]) {
    assert.ok(html.includes(`id="${id}"`), `Expected hosting/index.html to include id="${id}"`);
  }

  const privacySectionMatch = html.match(/<section id="privacySection"[\s\S]*?<\/section>/);
  assert.ok(privacySectionMatch, 'Expected #privacySection block in index.html');
  const privacyHtml = privacySectionMatch[0];

  for (const token of [
    'Firebase Authentication',
    'Google Sign-In',
    'Cloud Firestore',
    'Firebase Storage',
    'publicApproved == true',
    'UPI / RAZORPAY / CASH',
    'Firebase AI Logic (Gemini)',
    'RECORD_AUDIO',
    'CAMERA',
    'PickVisualMedia',
    'Google AdMob',
    'AD_ID',
    '02/44/01/28749/26',
    '16/12/2026',
    '2404',
    '21/04/2022',
    '476115',
    'jaybholegoshalasamiti0@gmail.com',
    'mailto:jaybholegoshalasamiti0@gmail.com',
    '8818846152',
    'tel:8818846152',
    'ग्राम मेहदोरा, तहसील पोरसा, विकासखंड पोरसा, जिला मुरैना, मध्य प्रदेश – 476115.',
    'Village Mehdora, Tehsil Porsa, Block Porsa, District Morena, Madhya Pradesh – 476115.',
    '7–8 वित्तीय वर्षों',
    '7–8 financial years',
    'Jay Bhole Goshala Samiti',
    'Jay Bhole Gosala Samiti',
    'जय भोले गौशाला समिति'
  ]) {
    assert.ok(privacyHtml.includes(token), `Expected #privacySection to include "${token}"`);
  }

  for (const placeholder of ['[OFFICIAL_CONTACT_EMAIL]', '[OFFICIAL_CONTACT_PHONE]', '[OFFICIAL_CONTACT_ADDRESS]']) {
    assert.equal(privacyHtml.includes(placeholder), false, `Placeholder ${placeholder} must be removed from #privacySection`);
  }

  const hiBlockMatch = privacyHtml.match(/<div id="privacyContentHi"[\s\S]*?<!-- ENGLISH PRIVACY POLICY -->/);
  const enBlockMatch = privacyHtml.match(/<div id="privacyContentEn"[\s\S]*$/);
  assert.ok(hiBlockMatch && enBlockMatch, 'Expected separate Hindi & English privacy blocks');
  for (const block of [hiBlockMatch[0], enBlockMatch[0]]) {
    assert.ok(block.includes('2404'));
    assert.ok(block.includes('21/04/2022'));
    assert.ok(block.includes('href="mailto:jaybholegoshalasamiti0@gmail.com"'));
    assert.ok(block.includes('href="tel:8818846152"'));
    assert.ok(block.includes('/delete-account'));
    assert.ok(block.includes('PUBLIC'));
    assert.ok(block.includes('STAFF'));
    assert.equal(block.includes('बटन उपलब्ध नहीं है'), false);
    assert.equal(block.includes('not yet implemented'), false);
  }

  // 4. DOM route rendering on /privacy-policy toggles cleanly between Hindi & English
  const vm = await import('node:vm');
  const appJsCode = fs.readFileSync(path.resolve(__dirname, 'app.js'), 'utf8');
  const elements = new Map();
  function makeClassList() {
    const set = new Set();
    return {
      add: (...cls) => cls.forEach((c) => set.add(c)),
      remove: (...cls) => cls.forEach((c) => set.delete(c)),
      toggle: (c, force) => {
        if (force === undefined) {
          if (set.has(c)) { set.delete(c); return false; }
          set.add(c); return true;
        }
        if (force) { set.add(c); return true; }
        set.delete(c); return false;
      },
      contains: (c) => set.has(c)
    };
  }
  function makeNode(id, tagName = 'div') {
    const listeners = {};
    return {
      id,
      tagName: tagName.toUpperCase(),
      value: '',
      href: '#',
      textContent: '',
      classList: makeClassList(),
      addEventListener(type, fn) { (listeners[type] ||= []).push(fn); },
      dispatchEvent(evt) {
        const e = Object.assign({ preventDefault() {}, target: this }, evt);
        for (const fn of listeners[evt.type] || []) fn(e);
      },
      focus() {},
      closest() { return null; },
      querySelectorAll() { return []; }
    };
  }
  for (const m of html.matchAll(/<([a-zA-Z0-9]+)[^>]*\bid="([^"]+)"/g)) {
    elements.set(m[2], makeNode(m[2], m[1]));
  }
  const docListeners = {};
  const sandbox = {
    console,
    setTimeout,
    clearTimeout,
    URL,
    window: null,
    document: {
      documentElement: { lang: 'hi' },
      head: { appendChild() {} },
      body: { classList: makeClassList() },
      title: '',
      getElementById: (id) => elements.get(id) || null,
      createElement: (tag) => makeNode('dyn_' + tag, tag),
      addEventListener: (t, fn) => { (docListeners[t] ||= []).push(fn); }
    },
    fetch: async () => ({ ok: false, status: 404, json: async () => ({}) }),
    navigator: { onLine: true },
    history: {
      pushState(_s, _t, url) {
        sandbox.location.pathname = String(url);
      },
      replaceState() {}
    },
    addEventListener() {},
    location: { pathname: '/privacy-policy', search: '', href: 'https://gen-lang-client-0821187064.web.app/privacy-policy' },
    encodeURIComponent,
    decodeURIComponent
  };
  sandbox.window = sandbox;
  sandbox.globalThis = sandbox;
  vm.createContext(sandbox);
  vm.runInContext(appJsCode, sandbox);
  for (const fn of docListeners.DOMContentLoaded || []) await fn();

  assert.equal(elements.get('privacySection').classList.contains('hidden'), false);
  assert.equal(elements.get('privacyContentHi').classList.contains('hidden'), false);
  assert.equal(elements.get('privacyContentEn').classList.contains('hidden'), true);

  elements.get('privacyLangEnBtn').dispatchEvent({ type: 'click' });
  assert.equal(elements.get('privacyContentHi').classList.contains('hidden'), true);
  assert.equal(elements.get('privacyContentEn').classList.contains('hidden'), false);
  assert.equal(elements.get('navPrivacyText').textContent, 'Privacy Policy');

  elements.get('langHiBtn').dispatchEvent({ type: 'click' });
  assert.equal(elements.get('privacyContentHi').classList.contains('hidden'), false);
  assert.equal(elements.get('privacyContentEn').classList.contains('hidden'), true);
});

test('Phase 1 Secure Account Deletion Portal: routes, rewrites, classification, endpoint calls, and full interactive DOM flow', async () => {
  // 1. Routing & Rewrites in firebase.json
  assert.deepEqual(app.resolveRoute('/delete-account', ''), { view: 'delete_account', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/delete-account/', ''), { view: 'delete_account', animalCode: null, cattleId: null });
  assert.equal(app.DELETE_ACCOUNT_PATH, '/delete-account');

  const fbJson = JSON.parse(fs.readFileSync(path.resolve(__dirname, '..', 'firebase.json'), 'utf8'));
  const rewrites = fbJson.hosting.rewrites;
  const delIdx = rewrites.findIndex((r) => r.source === '/delete-account' && r.destination === '/index.html');
  const delWildIdx = rewrites.findIndex((r) => r.source === '/delete-account/**' && r.destination === '/index.html');
  const wildIdx = rewrites.findIndex((r) => r.source === '**' && r.destination === '/index.html');
  assert.ok(delIdx >= 0, 'Expected /delete-account rewrite in firebase.json');
  assert.ok(delWildIdx >= 0, 'Expected /delete-account/** rewrite in firebase.json');
  assert.ok(delIdx < wildIdx, '/delete-account rewrite must appear before ** catch-all');

  // 2. Authoritative Response Classification
  const completedRes = app.classifyDeleteAccountOutcome(200, { ok: true, status: 'COMPLETED', jobId: 'JOB_200' }, 'hi');
  assert.equal(completedRes.ok, true);
  assert.equal(completedRes.outcomeKind, 'completed');
  assert.equal(completedRes.shouldSignOut, true);
  assert.equal(completedRes.jobId, 'JOB_200');

  const pendingRes = app.classifyDeleteAccountOutcome(202, { ok: false, status: 'FAILED_RETRYABLE', code: 'FAILED_RETRYABLE', jobId: 'JOB_202', nextRetryAtMs: 1760000000000 }, 'en');
  assert.equal(pendingRes.ok, false);
  assert.equal(pendingRes.outcomeKind, 'pending_retryable');
  assert.equal(pendingRes.shouldSignOut, true);
  assert.equal(pendingRes.jobId, 'JOB_202');
  assert.equal(pendingRes.nextRetryAtMs, 1760000000000);
  assert.ok(pendingRes.message.includes('~15 min retry'));

  const adminBlockedRes = app.classifyDeleteAccountOutcome(403, { code: 'ADMIN_DELETION_DEFERRED' }, 'hi');
  assert.equal(adminBlockedRes.outcomeKind, 'admin_deferred');
  assert.equal(adminBlockedRes.shouldSignOut, false);

  const reauthRes = app.classifyDeleteAccountOutcome(403, { code: 'REAUTH_REQUIRED' }, 'en');
  assert.equal(reauthRes.outcomeKind, 'reauth_required');
  assert.equal(reauthRes.shouldSignOut, false);

  const inProgRes = app.classifyDeleteAccountOutcome(409, { code: 'DELETION_IN_PROGRESS', jobId: 'JOB_PROG' }, 'hi');
  assert.equal(inProgRes.outcomeKind, 'in_progress');
  assert.equal(inProgRes.shouldSignOut, false);
  assert.equal(inProgRes.jobId, 'JOB_PROG');

  const escalatedRes = app.classifyDeleteAccountOutcome(409, { code: 'DELETION_ESCALATED', jobId: 'JOB_ESC' }, 'en');
  assert.equal(escalatedRes.outcomeKind, 'escalated');
  assert.equal(escalatedRes.shouldSignOut, true);
  assert.equal(escalatedRes.jobId, 'JOB_ESC');

  const unauthRes = app.classifyDeleteAccountOutcome(401, { code: 'APP_CHECK_INVALID_OR_MISSING' }, 'hi');
  assert.equal(unauthRes.outcomeKind, 'unauthorized');
  assert.equal(unauthRes.shouldSignOut, false);

  // 3. Endpoint invocation contract, headers & App Check retry
  const capturedCalls = [];
  const validAppCheckJwt = 'eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJhYyJ9.signature1234567890';
  const refreshedAppCheckJwt = 'eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJhYzIifQ.freshsig1234567890';
  const mockFetchWithRetry = async (url, opts) => {
    capturedCalls.push({ url, headers: opts.headers, body: opts.body });
    if (capturedCalls.length === 1) {
      return {
        ok: false,
        status: 401,
        json: async () => ({ ok: false, code: 'APP_CHECK_INVALID_OR_MISSING' })
      };
    }
    return {
      ok: true,
      status: 200,
      json: async () => ({ ok: true, status: 'COMPLETED', jobId: 'JOB_API_OK' })
    };
  };

  const callOutcome = await app.callDeleteUserAccountEndpoint(
    'https://us-central1-gen-lang-client-0821187064.cloudfunctions.net',
    mockFetchWithRetry,
    {
      lang: 'hi',
      getIdToken: async () => 'test_id_token_123',
      getAppCheckToken: async (force) => (force ? refreshedAppCheckJwt : validAppCheckJwt)
    }
  );

  assert.equal(callOutcome.ok, true);
  assert.equal(callOutcome.outcomeKind, 'completed');
  assert.equal(callOutcome.jobId, 'JOB_API_OK');
  assert.equal(capturedCalls.length, 2);
  assert.equal(
    capturedCalls[0].url,
    'https://us-central1-gen-lang-client-0821187064.cloudfunctions.net/deleteUserAccount'
  );
  assert.equal(capturedCalls[0].headers['Authorization'], 'Bearer test_id_token_123');
  assert.equal(capturedCalls[0].headers['X-Firebase-AppCheck'], validAppCheckJwt);
  assert.equal(capturedCalls[0].body, '{}');
  assert.equal(capturedCalls[1].headers['X-Firebase-AppCheck'], refreshedAppCheckJwt);

  // 4. Provider kind resolution and admin check helpers
  assert.equal(app.resolveWebAuthProviderKind(null), 'unsupported');
  assert.equal(app.resolveWebAuthProviderKind({ providerData: [] }), 'unsupported');
  assert.equal(app.resolveWebAuthProviderKind({ providerData: [{ providerId: 'google.com' }] }), 'google.com');
  assert.equal(app.resolveWebAuthProviderKind({ providerData: [{ providerId: 'password' }] }), 'password');
  assert.equal(
    app.resolveWebAuthProviderKind({ providerData: [{ providerId: 'google.com' }, { providerId: 'password' }] }),
    'both'
  );

  assert.equal(await app.checkWebUserIsAdmin({ uid: 'u1', getIdTokenResult: async () => ({ claims: { admin: true } }) }), true);
  assert.equal(await app.checkWebUserIsAdmin({ uid: 'u2', getIdTokenResult: async () => ({ claims: { role: 'ADMIN' } }) }), true);
  assert.equal(await app.checkWebUserIsAdmin({ uid: 'u3', email: 'bhagwankibaat4@gmail.com' }), true);
  assert.equal(await app.checkWebUserIsAdmin({ uid: 'u4', email: 'normal@example.com', getIdTokenResult: async () => ({ claims: {} }) }), false);

  // 5. Interactive DOM Test for /delete-account (No Android App required)
  const vm = await import('node:vm');
  const html = fs.readFileSync(path.resolve(__dirname, 'index.html'), 'utf8');
  const appJsCode = fs.readFileSync(path.resolve(__dirname, 'app.js'), 'utf8');
  const elements = new Map();
  function makeClassList() {
    const set = new Set();
    return {
      add: (...cls) => cls.forEach((c) => set.add(c)),
      remove: (...cls) => cls.forEach((c) => set.delete(c)),
      toggle: (c, force) => {
        if (force === undefined) {
          if (set.has(c)) { set.delete(c); return false; }
          set.add(c); return true;
        }
        if (force) { set.add(c); return true; }
        set.delete(c); return false;
      },
      contains: (c) => set.has(c)
    };
  }
  function makeNode(id, tagName = 'div') {
    const listeners = {};
    return {
      id,
      tagName: tagName.toUpperCase(),
      value: '',
      checked: false,
      disabled: false,
      href: '#',
      textContent: '',
      classList: makeClassList(),
      addEventListener(type, fn) { (listeners[type] ||= []).push(fn); },
      dispatchEvent(evt) {
        const e = Object.assign({ preventDefault() {}, target: this }, evt);
        for (const fn of listeners[evt.type] || []) fn(e);
      },
      focus() {},
      closest() { return null; },
      querySelectorAll() { return []; }
    };
  }
  for (const m of html.matchAll(/<([a-zA-Z0-9]+)[^>]*\bid="([^"]+)"/g)) {
    elements.set(m[2], makeNode(m[2], m[1]));
  }
  const docListeners = {};
  let fakeWebEndpointCalled = false;
  let authObserver = null;
  const mockWebUser = {
    uid: 'u_web_donor',
    email: 'gau_bhakt@example.com',
    providerData: [{ providerId: 'password' }],
    getIdToken: async () => 'test_jwt_web',
    getIdTokenResult: async () => ({ claims: {} }),
    reauthenticateWithCredential: async () => ({ user: mockWebUser })
  };
  const fakeAuth = {
    currentUser: null,
    signInWithPopup: async () => {
      fakeAuth.currentUser = mockWebUser;
      if (authObserver) authObserver(mockWebUser);
      return { user: mockWebUser };
    },
    signInWithEmailAndPassword: async (_email, _pwd) => {
      fakeAuth.currentUser = mockWebUser;
      if (authObserver) authObserver(mockWebUser);
      return { user: mockWebUser };
    },
    signOut: async () => {
      fakeAuth.currentUser = null;
      if (authObserver) authObserver(null);
    },
    onAuthStateChanged: (cb) => {
      authObserver = cb;
    }
  };

  const sandbox = {
    console,
    setTimeout,
    clearTimeout,
    URL,
    window: null,
    __JBGS_FIREBASE_WEB_CONFIG__: { recaptchaSiteKey: '6LcTestEnterpriseSiteKey123' },
    firebase: {
      apps: [{}],
      auth: Object.assign(function () { return fakeAuth; }, {
        GoogleAuthProvider: function () {},
        EmailAuthProvider: {
          credential: (e, p) => ({ email: e, password: p })
        }
      }),
      appCheck: function () {
        return {
          activate: () => {},
          getToken: async () => ({ token: 'eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ3ZWIifQ.signature1234567890' })
        };
      }
    },
    document: {
      documentElement: { lang: 'hi' },
      head: { appendChild() {} },
      body: { classList: makeClassList() },
      title: '',
      getElementById: (id) => elements.get(id) || null,
      createElement: (tag) => makeNode('dyn_' + tag, tag),
      addEventListener: (t, fn) => { (docListeners[t] ||= []).push(fn); }
    },
    fetch: async (url) => {
      if (String(url).endsWith('/deleteUserAccount')) {
        fakeWebEndpointCalled = true;
        return {
          ok: true,
          status: 200,
          json: async () => ({ ok: true, status: 'COMPLETED', jobId: 'JOB_WEB_SUCCESS_99' })
        };
      }
      return { ok: false, status: 404, json: async () => ({}) };
    },
    navigator: { onLine: true },
    history: {
      pushState(_s, _t, url) {
        sandbox.location.pathname = String(url);
      },
      replaceState() {}
    },
    addEventListener() {},
    location: { pathname: '/delete-account', search: '', href: 'https://gen-lang-client-0821187064.web.app/delete-account' },
    encodeURIComponent,
    decodeURIComponent
  };
  sandbox.window = sandbox;
  sandbox.globalThis = sandbox;
  vm.createContext(sandbox);
  vm.runInContext(appJsCode, sandbox);
  for (const fn of docListeners.DOMContentLoaded || []) await fn();

  // A. Standalone Web portal initially renders Signed-Out View with Impact Disclosure
  assert.equal(elements.get('deleteAccountSection').classList.contains('hidden'), false);
  assert.equal(elements.get('delSignedOutCard').classList.contains('hidden'), false);
  assert.equal(elements.get('delSignedInCard').classList.contains('hidden'), true);
  assert.equal(elements.get('delOutcomeCard').classList.contains('hidden'), true);
  assert.ok(elements.get('delDeletedHeading').textContent.includes('हटाया'));
  assert.ok(elements.get('delPreservedHeading').textContent.includes('सुरक्षित'));
  assert.equal(elements.get('delDeletedBodyHi').classList.contains('hidden'), false);
  assert.equal(elements.get('delDeletedBodyEn').classList.contains('hidden'), true);
  assert.equal(elements.get('delPreservedBodyHi').classList.contains('hidden'), false);
  assert.equal(elements.get('delPreservedBodyEn').classList.contains('hidden'), true);

  // Switch to English and confirm bilingual bodies toggle cleanly
  await elements.get('langEnBtn').dispatchEvent({ type: 'click' });
  assert.equal(elements.get('delDeletedBodyHi').classList.contains('hidden'), true);
  assert.equal(elements.get('delDeletedBodyEn').classList.contains('hidden'), false);
  assert.equal(elements.get('delPreservedBodyHi').classList.contains('hidden'), true);
  assert.equal(elements.get('delPreservedBodyEn').classList.contains('hidden'), false);
  await elements.get('langHiBtn').dispatchEvent({ type: 'click' });

  // B. Sign in with Email and Password
  elements.get('delEmailInput').value = 'gau_bhakt@example.com';
  elements.get('delPasswordInput').value = 'password123';
  await elements.get('delEmailAuthForm').dispatchEvent({ type: 'submit' });
  await new Promise((r) => setTimeout(r, 20));

  assert.equal(elements.get('delSignedOutCard').classList.contains('hidden'), true);
  assert.equal(elements.get('delSignedInCard').classList.contains('hidden'), false);
  assert.equal(elements.get('delUserEmailText').textContent, 'gau_bhakt@example.com');
  assert.equal(elements.get('delReauthPasswordWrap').classList.contains('hidden'), false);
  assert.equal(elements.get('delConfirmBox').classList.contains('hidden'), true);

  // C. Enter password and verify
  elements.get('delReauthPasswordInput').value = 'secret_gau_pass';
  await elements.get('delReauthPasswordBtn').dispatchEvent({ type: 'click' });
  await new Promise((r) => setTimeout(r, 20));

  assert.equal(elements.get('delReauthVerifiedBanner').classList.contains('hidden'), false);
  assert.equal(elements.get('delConfirmBox').classList.contains('hidden'), false);
  assert.equal(elements.get('delExecuteBtn').disabled, true, 'Execute button must be disabled until checked');

  // D. Check final warning checkbox and execute
  elements.get('delConfirmCheckbox').checked = true;
  elements.get('delConfirmCheckbox').dispatchEvent({ type: 'change' });
  assert.equal(elements.get('delExecuteBtn').disabled, false, 'Execute button must be enabled when checked');

  // Execute deletion -> 200 COMPLETED -> signs out and displays outcome card
  await elements.get('delExecuteBtn').dispatchEvent({ type: 'click' });
  await new Promise((r) => setTimeout(r, 30));

  assert.equal(fakeWebEndpointCalled, true);
  assert.equal(elements.get('delOutcomeCard').classList.contains('hidden'), false);
  assert.equal(elements.get('delOutcomeCard').classList.contains('del-outcome-success'), true);
  assert.equal(elements.get('delOutcomeJobVal').textContent, 'JOB_WEB_SUCCESS_99');
  assert.equal(elements.get('delSignedInCard').classList.contains('hidden'), true);
  assert.equal(elements.get('delSignedOutCard').classList.contains('hidden'), true);

  // E. Language switch toggles outcome card labels cleanly
  elements.get('langEnBtn').dispatchEvent({ type: 'click' });
  assert.equal(elements.get('delOutcomeTitle').textContent, 'Account Permanently Deleted');
  elements.get('langHiBtn').dispatchEvent({ type: 'click' });
  assert.equal(elements.get('delOutcomeTitle').textContent, 'खाता सफलतापूर्वक हटा दिया गया');
  elements.get('langEnBtn').dispatchEvent({ type: 'click' });
  assert.equal(elements.get('delOutcomeTitle').textContent, 'Account Permanently Deleted');
  elements.get('langHiBtn').dispatchEvent({ type: 'click' });
  assert.equal(elements.get('delOutcomeTitle').textContent, 'खाता सफलतापूर्वक हटा दिया गया');
});

test('Bilingual Terms of Service Page & Footer Links: routes, firebase.json rewrites, honest disclosures & DOM switch', async () => {
  // 1. Routing resolves /terms-of-service and /terms cleanly without disturbing existing routes
  assert.deepEqual(app.resolveRoute('/terms-of-service', ''), { view: 'terms', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/terms-of-service/', ''), { view: 'terms', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/terms', ''), { view: 'terms', animalCode: null, cattleId: null });
  assert.equal(app.TERMS_OF_SERVICE_PATH, '/terms-of-service');
  assert.deepEqual(app.resolveRoute('/', ''), { view: 'home', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/privacy-policy', ''), { view: 'privacy', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/delete-account', ''), { view: 'delete_account', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/donate', ''), { view: 'donate', animalCode: null, cattleId: null });
  assert.deepEqual(app.resolveRoute('/cattle/JBGS-G-357', ''), { view: 'cattle', animalCode: 'JBGS-G-357', cattleId: 'JBGS-G-357' });

  // 2. firebase.json rewrites map /terms-of-service, /terms-of-service/**, and /terms before wildcard **
  const fbJson = JSON.parse(fs.readFileSync(path.resolve(__dirname, '..', 'firebase.json'), 'utf8'));
  const rewrites = fbJson.hosting.rewrites;
  const termsIdx = rewrites.findIndex((r) => r.source === '/terms-of-service' && r.destination === '/index.html');
  const termsWildIdx = rewrites.findIndex((r) => r.source === '/terms-of-service/**' && r.destination === '/index.html');
  const termsShortIdx = rewrites.findIndex((r) => r.source === '/terms' && r.destination === '/index.html');
  const wildIdx = rewrites.findIndex((r) => r.source === '**' && r.destination === '/index.html');
  assert.ok(termsIdx >= 0, 'Expected /terms-of-service rewrite in firebase.json');
  assert.ok(termsWildIdx >= 0, 'Expected /terms-of-service/** rewrite in firebase.json');
  assert.ok(termsShortIdx >= 0, 'Expected /terms rewrite in firebase.json');
  assert.ok(termsIdx < wildIdx, '/terms-of-service rewrite must appear before ** catch-all');
  assert.ok(termsShortIdx < wildIdx, '/terms rewrite must appear before ** catch-all');

  // 3. hosting/index.html contains Hindi & English Terms blocks, footer links, verified contact details, and zero placeholders
  const html = fs.readFileSync(path.resolve(__dirname, 'index.html'), 'utf8');
  for (const id of [
    'navTermsBtn',
    'homeHomeLink',
    'homeTermsLink',
    'siteFooter',
    'footerHomeLink',
    'footerPrivacyLink',
    'footerTermsLink',
    'footerDeleteAccountLink',
    'privacyTermsLinkHi',
    'privacyTermsLinkEn',
    'termsSection',
    'termsLangHiBtn',
    'termsLangEnBtn',
    'termsContentHi',
    'termsContentEn',
    'termsPrivacyLinkHi',
    'termsPrivacyLinkEn',
    'termsEmailLinkHi',
    'termsPhoneLinkHi',
    'termsEmailLinkEn',
    'termsPhoneLinkEn'
  ]) {
    assert.ok(html.includes(`id="${id}"`), `Expected hosting/index.html to include id="${id}"`);
  }

  const termsSectionMatch = html.match(/<section id="termsSection"[\s\S]*?<\/section>/);
  assert.ok(termsSectionMatch, 'Expected #termsSection block in index.html');
  const termsHtml = termsSectionMatch[0];

  for (const token of [
    'जय भोले गौशाला समिति',
    'Jay Bhole Gosala Samiti',
    '2404',
    '21/04/2022',
    'jaybholegoshalasamiti0@gmail.com',
    'mailto:jaybholegoshalasamiti0@gmail.com',
    '8818846152',
    'tel:8818846152',
    'UPI / RAZORPAY / CASH',
    'VERIFIED_SUCCESS',
    'गौदत्तक',
    'Cow Sponsorship',
    'AI',
    'Veterinarian',
    'पशु चिकित्सक',
    '/privacy-policy',
    '/delete-account'
  ]) {
    assert.ok(termsHtml.includes(token), `Expected #termsSection to include "${token}"`);
  }

  // No unverified claims or placeholders
  for (const forbidden of ['[OFFICIAL_CONTACT_EMAIL]', '[OFFICIAL_CONTACT_PHONE]', '[OFFICIAL_CONTACT_ADDRESS]', '[यहाँ बाद में भरेंगे]', '80G', '12A', 'FCRA']) {
    assert.equal(termsHtml.includes(forbidden), false, `Forbidden/unverified token "${forbidden}" must not appear in #termsSection`);
  }

  // 4. DOM route rendering on /terms-of-service toggles cleanly between Hindi & English and shows global footer
  const vm = await import('node:vm');
  const appJsCode = fs.readFileSync(path.resolve(__dirname, 'app.js'), 'utf8');
  const elements = new Map();
  function makeClassList() {
    const set = new Set();
    return {
      add: (...cls) => cls.forEach((c) => set.add(c)),
      remove: (...cls) => cls.forEach((c) => set.delete(c)),
      toggle: (c, force) => {
        if (force === undefined) {
          if (set.has(c)) { set.delete(c); return false; }
          set.add(c); return true;
        }
        if (force) { set.add(c); return true; }
        set.delete(c); return false;
      },
      contains: (c) => set.has(c)
    };
  }
  function makeNode(id, tagName = 'div') {
    const listeners = {};
    return {
      id,
      tagName: tagName.toUpperCase(),
      value: '',
      href: '#',
      textContent: '',
      classList: makeClassList(),
      addEventListener(type, fn) { (listeners[type] ||= []).push(fn); },
      dispatchEvent(evt) {
        const e = Object.assign({ preventDefault() {}, target: this }, evt);
        for (const fn of listeners[evt.type] || []) fn(e);
      },
      focus() {},
      closest() { return null; },
      querySelectorAll() { return []; }
    };
  }
  for (const m of html.matchAll(/<([a-zA-Z0-9]+)[^>]*\bid="([^"]+)"/g)) {
    elements.set(m[2], makeNode(m[2], m[1]));
  }
  const docListeners = {};
  const sandbox = {
    console,
    setTimeout,
    clearTimeout,
    URL,
    window: null,
    document: {
      documentElement: { lang: 'hi' },
      head: { appendChild() {} },
      body: { classList: makeClassList() },
      title: '',
      getElementById: (id) => elements.get(id) || null,
      createElement: (tag) => makeNode('dyn_' + tag, tag),
      addEventListener: (t, fn) => { (docListeners[t] ||= []).push(fn); }
    },
    fetch: async () => ({ ok: false, status: 404, json: async () => ({}) }),
    navigator: { onLine: true },
    history: {
      pushState(_s, _t, url) {
        sandbox.location.pathname = String(url);
      },
      replaceState() {}
    },
    addEventListener() {},
    location: { pathname: '/terms-of-service', search: '', href: 'https://gen-lang-client-0821187064.web.app/terms-of-service' },
    encodeURIComponent,
    decodeURIComponent
  };
  sandbox.window = sandbox;
  sandbox.globalThis = sandbox;
  vm.createContext(sandbox);
  vm.runInContext(appJsCode, sandbox);
  for (const fn of docListeners.DOMContentLoaded || []) await fn();

  assert.equal(elements.get('termsSection').classList.contains('hidden'), false);
  assert.equal(elements.get('privacySection').classList.contains('hidden'), true);
  assert.equal(elements.get('homeDashboard').classList.contains('hidden'), true);
  assert.equal(elements.get('siteFooter').classList.contains('hidden'), false);
  assert.equal(elements.get('termsContentHi').classList.contains('hidden'), false);
  assert.equal(elements.get('termsContentEn').classList.contains('hidden'), true);

  elements.get('termsLangEnBtn').dispatchEvent({ type: 'click' });
  assert.equal(elements.get('termsContentHi').classList.contains('hidden'), true);
  assert.equal(elements.get('termsContentEn').classList.contains('hidden'), false);
  assert.equal(elements.get('navTermsText').textContent, 'Terms of Service');
  assert.equal(elements.get('footerTermsLink').textContent, 'Terms of Service (सेवा की शर्तें)');
  assert.equal(elements.get('footerHomeLink').textContent, 'Homepage (होमपेज)');

  // Navigate to Homepage -> home footer visible, secondary global footer hidden
  elements.get('footerHomeLink').dispatchEvent({ type: 'click' });
  assert.equal(elements.get('homeDashboard').classList.contains('hidden'), false);
  assert.equal(elements.get('termsSection').classList.contains('hidden'), true);
  assert.equal(elements.get('siteFooter').classList.contains('hidden'), true);
});



