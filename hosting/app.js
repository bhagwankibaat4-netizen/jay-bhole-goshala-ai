/**
 * Jay Bhole Gosala Samiti — Official Web Portal & Public Digital Cattle Profile
 * Routes cleanly:
 *  - `/` (and `/index.html`)             -> Home Dashboard (with Cow ID lookup & Goshala overview)
 *  - `/cattle/<validAnimalCode>`         -> Full Public Digital Cattle Profile from Firestore & Storage
 *  - `/cattle/...` (missing/invalid ID)  -> Dedicated Invalid QR Code screen (with Home link)
 *  - Any other unknown path              -> Clean Page Not Found screen (with Home link)
 */
(function (root) {
  'use strict';

  var FIREBASE_PROJECT_ID = 'gen-lang-client-0821187064';
  var FIRESTORE_DATABASE_ID = 'ai-studio-android-5ee9bbf0-cdf7-4202-8155-b40c385da917';
  var FIREBASE_STORAGE_BUCKET = 'gen-lang-client-0821187064.firebasestorage.app';
  var PUBLIC_HOSTING_ORIGIN = 'https://gen-lang-client-0821187064.web.app';
  var PRIVACY_POLICY_PATH = '/privacy-policy';
  var TERMS_OF_SERVICE_PATH = '/terms-of-service';
  var DELETE_ACCOUNT_PATH = '/delete-account';
  var ANIMAL_CODE_REGEX = /^[A-Z0-9][A-Z0-9_-]{1,39}$/;
  var CATTLE_ID_REGEX = /^[A-Za-z0-9][A-Za-z0-9_-]{1,127}$/;

  /**
   * Firebase Web App Check Configuration (Zero Client-Side Gemini API Keys).
   * - Production always enforces reCAPTCHA Enterprise / v3 App Check attestation.
   * - Localhost debug token is strictly restricted to localhost / 127.0.0.1.
   * - All Gemini API calls from Web MUST go through a server-side endpoint or Firebase AI Logic
   *   with X-Firebase-AppCheck attestation — never with a client-embedded Gemini API key.
   */
  var WEB_APP_CHECK_CONFIG = Object.freeze({
    projectId: FIREBASE_PROJECT_ID,
    provider: 'recaptcha-enterprise',
    isTokenAutoRefreshEnabled: true,
    enforceInProduction: true,
    allowLocalhostDebugToken: true,
    headerName: 'X-Firebase-AppCheck'
  });

  var webAppCheckState = {
    initialized: false,
    provider: 'none',
    instance: null,
    getTokenFn: null,
    lastError: null
  };

  function isLocalhostHostname(hostname) {
    var host = String(hostname || '').trim().toLowerCase();
    return host === 'localhost' || host === '127.0.0.1' || host === '[::1]';
  }

  function isValidJwtLikeToken(token) {
    if (typeof token !== 'string') return false;
    var clean = token.trim();
    if (clean.length < 16) return false;
    return clean.split('.').length >= 3;
  }

  function initWebAppCheck(firebaseSdk, webConfig, hostnameOverride) {
    var host =
      typeof hostnameOverride === 'string'
        ? hostnameOverride
        : (typeof window !== 'undefined' && window.location ? window.location.hostname : '');
    var cfg = webConfig || (root && root.__JBGS_FIREBASE_WEB_CONFIG__) || null;

    // Localhost-only debug token support (NEVER enabled on production web origins)
    if (cfg && cfg.debugToken && isLocalhostHostname(host) && WEB_APP_CHECK_CONFIG.allowLocalhostDebugToken) {
      if (typeof self !== 'undefined') {
        self.FIREBASE_APPCHECK_DEBUG_TOKEN = cfg.debugToken;
      }
    }

    if (!firebaseSdk || !cfg || !cfg.recaptchaSiteKey) {
      webAppCheckState.initialized = false;
      webAppCheckState.provider = 'unconfigured';
      webAppCheckState.instance = null;
      webAppCheckState.getTokenFn = null;
      webAppCheckState.lastError = !cfg || !cfg.recaptchaSiteKey ? 'missing_web_recaptcha_site_key' : 'missing_sdk';
      return { initialized: false, provider: webAppCheckState.provider, reason: webAppCheckState.lastError };
    }

    try {
      var providerInstance = null;
      var providerName = 'recaptcha-enterprise';
      if (typeof firebaseSdk.ReCaptchaEnterpriseProvider === 'function') {
        providerInstance = new firebaseSdk.ReCaptchaEnterpriseProvider(cfg.recaptchaSiteKey);
      } else if (typeof firebaseSdk.ReCaptchaV3Provider === 'function') {
        providerInstance = new firebaseSdk.ReCaptchaV3Provider(cfg.recaptchaSiteKey);
        providerName = 'recaptcha-v3';
      } else {
        throw new Error('No supported Web App Check reCAPTCHA provider available in SDK');
      }

      var appCheckInstance = firebaseSdk.initializeAppCheck(firebaseSdk.app, {
        provider: providerInstance,
        isTokenAutoRefreshEnabled: WEB_APP_CHECK_CONFIG.isTokenAutoRefreshEnabled
      });

      webAppCheckState.initialized = true;
      webAppCheckState.provider = providerName;
      webAppCheckState.instance = appCheckInstance;
      webAppCheckState.getTokenFn =
        typeof firebaseSdk.getToken === 'function'
          ? function (forceRefresh) {
              return firebaseSdk.getToken(appCheckInstance, Boolean(forceRefresh));
            }
          : null;
      webAppCheckState.lastError = null;
      return { initialized: true, provider: providerName, reason: null };
    } catch (err) {
      webAppCheckState.initialized = false;
      webAppCheckState.provider = 'error';
      webAppCheckState.instance = null;
      webAppCheckState.getTokenFn = null;
      webAppCheckState.lastError = err && err.message ? String(err.message) : 'app_check_init_failed';
    return { initialized: false, provider: 'error', reason: webAppCheckState.lastError };
    }
  }

  function resolveWebRecaptchaSiteKey(doc) {
    if (root && root.__JBGS_FIREBASE_WEB_CONFIG__ && root.__JBGS_FIREBASE_WEB_CONFIG__.recaptchaSiteKey) {
      return String(root.__JBGS_FIREBASE_WEB_CONFIG__.recaptchaSiteKey).trim();
    }
    var documentObj = doc || (typeof document !== 'undefined' ? document : null);
    if (!documentObj || typeof documentObj.querySelector !== 'function') return '';
    var meta = documentObj.querySelector('meta[name="firebase-recaptcha-site-key"]');
    return meta && typeof meta.getAttribute === 'function'
      ? String(meta.getAttribute('content') || '').trim()
      : '';
  }

  var webAuthState = {
    initialized: false,
    user: null,
    authInstance: null,
    googleProvider: null,
    emailAuthProvider: null,
    signInWithPopupFn: null,
    signInWithEmailAndPasswordFn: null,
    reauthenticateWithPopupFn: null,
    reauthenticateWithCredentialFn: null,
    signOutFn: null,
    lastError: null
  };

  function initWebAuth(authSdk) {
    if (!authSdk || !authSdk.auth) {
      webAuthState.initialized = false;
      webAuthState.authInstance = null;
      webAuthState.googleProvider = null;
      webAuthState.emailAuthProvider = null;
      webAuthState.signInWithPopupFn = null;
      webAuthState.signInWithEmailAndPasswordFn = null;
      webAuthState.reauthenticateWithPopupFn = null;
      webAuthState.reauthenticateWithCredentialFn = null;
      webAuthState.signOutFn = null;
      webAuthState.user = null;
      return { initialized: false };
    }
    webAuthState.initialized = true;
    webAuthState.authInstance = authSdk.auth;
    webAuthState.googleProvider = authSdk.googleProvider || null;
    webAuthState.emailAuthProvider = authSdk.emailAuthProvider || null;
    webAuthState.signInWithPopupFn = typeof authSdk.signInWithPopup === 'function' ? authSdk.signInWithPopup : null;
    webAuthState.signInWithEmailAndPasswordFn = typeof authSdk.signInWithEmailAndPassword === 'function' ? authSdk.signInWithEmailAndPassword : null;
    webAuthState.reauthenticateWithPopupFn = typeof authSdk.reauthenticateWithPopup === 'function' ? authSdk.reauthenticateWithPopup : null;
    webAuthState.reauthenticateWithCredentialFn = typeof authSdk.reauthenticateWithCredential === 'function' ? authSdk.reauthenticateWithCredential : null;
    webAuthState.signOutFn = typeof authSdk.signOut === 'function' ? authSdk.signOut : null;
    webAuthState.user = authSdk.auth.currentUser || null;
    webAuthState.lastError = null;
    return { initialized: true, user: webAuthState.user };
  }

  function resolveWebAuthProviderKind(authUser) {
    if (!authUser || !Array.isArray(authUser.providerData)) return 'unsupported';
    var hasGoogle = false;
    var hasPassword = false;
    for (var i = 0; i < authUser.providerData.length; i++) {
      var pid = String((authUser.providerData[i] && authUser.providerData[i].providerId) || '').trim();
      if (pid === 'google.com') hasGoogle = true;
      if (pid === 'password') hasPassword = true;
    }
    if (hasPassword && !hasGoogle) return 'password';
    if (hasGoogle && !hasPassword) return 'google.com';
    if (hasPassword && hasGoogle) return 'both';
    return 'unsupported';
  }

  async function checkWebUserIsAdmin(authUser) {
    if (!authUser || !authUser.uid) return false;
    try {
      if (typeof authUser.getIdTokenResult === 'function') {
        var res = await authUser.getIdTokenResult(false);
        var claims = (res && res.claims) || {};
        if (claims.admin === true || String(claims.role || '').toUpperCase() === 'ADMIN') {
          return true;
        }
      }
    } catch (_) {}
    var email = String(authUser.email || '').trim().toLowerCase();
    return email === 'bhagwankibaat4@gmail.com';
  }

  async function getWebAuthIdToken(forceRefresh) {
    var user = webAuthState.user || (webAuthState.authInstance && webAuthState.authInstance.currentUser) || null;
    if (!user || typeof user.getIdToken !== 'function') return '';
    try {
      var tok = await user.getIdToken(Boolean(forceRefresh));
      return typeof tok === 'string' ? tok.trim() : '';
    } catch (err) {
      webAuthState.lastError = err && err.message ? String(err.message) : 'auth_token_failed';
      return '';
    }
  }

  function buildDonateAuthAndAppCheckBannerState(authUser, appCheckInfo, lang) {
    var isEn = lang === 'en';
    var acReady = Boolean(appCheckInfo && appCheckInfo.initialized);
    var acReason = appCheckInfo && appCheckInfo.lastError ? String(appCheckInfo.lastError) : '';
    if (authUser && authUser.uid) {
      var label = String(authUser.email || authUser.displayName || authUser.uid).trim();
      if (!acReady) {
        return {
          signedIn: true,
          appCheckReady: false,
          tone: 'warn',
          title: isEn ? 'Signed in (' + label + ') — App Check Warning' : 'साइन-इन सक्रिय (' + label + ') — App Check चेतावनी',
          message: isEn
            ? 'Security verification (reCAPTCHA App Check) is unavailable (' + (acReason || 'pending') + '). Reload the page or allow reCAPTCHA to complete donation verification.'
            : 'सुरक्षा सत्यापन (reCAPTCHA App Check) अभी सक्रिय नहीं हुआ (' + (acReason || 'pending') + ')। कृपया पेज रीलोड करें या ब्राउज़र में reCAPTCHA अनुमति दें।',
          showSignInBtn: false,
          showSignOutBtn: true,
          signInBtnText: isEn ? 'Sign in with Google' : 'Google से साइन-इन करें',
          signOutBtnText: isEn ? 'Sign out' : 'साइन-आउट'
        };
      }
      return {
        signedIn: true,
        appCheckReady: true,
        tone: 'ready',
        title: isEn ? 'Verified Session: ' + label : 'सुरक्षित सत्र सक्रिय: ' + label,
        message: isEn
          ? 'Firebase Auth and App Check verification are active. You can submit your donation record safely.'
          : 'Firebase Auth व App Check सत्यापन सक्रिय है। आप सुरक्षित रूप से दान विवरण दर्ज कर सकते हैं।',
        showSignInBtn: false,
        showSignOutBtn: true,
        signInBtnText: isEn ? 'Sign in with Google' : 'Google से साइन-इन करें',
        signOutBtnText: isEn ? 'Sign out' : 'साइन-आउट'
      };
    }

    return {
      signedIn: false,
      appCheckReady: acReady,
      tone: 'warn',
      title: isEn ? 'Google Sign-In required for secure donation' : 'सुरक्षित दान हेतु Google साइन-इन आवश्यक है',
      message: isEn
        ? 'Sign in with Google so your donation and verified receipt are securely linked to your account (Firebase Auth + App Check).'
        : 'सर्वर-सत्यापित रसीद और सुरक्षा (Firebase Auth + App Check) के लिए कृपया Google से साइन-इन करें।',
      showSignInBtn: true,
      showSignOutBtn: false,
      signInBtnText: isEn ? 'Sign in with Google' : 'Google से साइन-इन करें',
      signOutBtnText: isEn ? 'Sign out' : 'साइन-आउट'
    };
  }

  async function getWebAppCheckToken(forceRefresh) {
    if (!webAppCheckState.initialized || typeof webAppCheckState.getTokenFn !== 'function') {
      return null;
    }
    try {
      var result = await webAppCheckState.getTokenFn(Boolean(forceRefresh));
      var token = result && typeof result.token === 'string' ? result.token.trim() : '';
      return isValidJwtLikeToken(token) ? token : null;
    } catch (err) {
      webAppCheckState.lastError = err && err.message ? String(err.message) : 'token_fetch_failed';
      return null;
    }
  }

  function buildFirestoreRequestHeaders(extraHeaders, appCheckToken) {
    var headers = { Accept: 'application/json' };
    if (extraHeaders && typeof extraHeaders === 'object') {
      var keys = Object.keys(extraHeaders);
      for (var i = 0; i < keys.length; i++) {
        headers[keys[i]] = extraHeaders[keys[i]];
      }
    }
    if (isValidJwtLikeToken(appCheckToken)) {
      headers[WEB_APP_CHECK_CONFIG.headerName] = appCheckToken.trim();
    }
    return headers;
  }

  function parseGroundedVetSources(rawSources, fallbackDate) {
    if (!Array.isArray(rawSources)) return [];
    var today = String(fallbackDate || new Date().toISOString().slice(0, 10));
    var out = [];
    var seen = {};
    for (var i = 0; i < rawSources.length && out.length < 10; i++) {
      var item = rawSources[i];
      if (!item || typeof item !== 'object') continue;
      var url = String(item.url || item.uri || '').trim();
      if (!/^https:\/\//i.test(url)) continue;
      if (seen[url]) continue;
      seen[url] = true;
      var domain = String(item.domain || '').trim();
      if (!domain) {
        try {
          domain = new URL(url).hostname.replace(/^www\./i, '');
        } catch (_) {
          domain = '';
        }
      }
      out.push({
        title: String(item.title || domain || 'Veterinary Source').trim(),
        url: url,
        domain: domain,
        retrievedDate: String(item.retrievedDate || item.date || today).trim()
      });
    }
    return out;
  }

  function classifyWebAiHttpError(status) {
    if (status === 401) {
      return {
        error: 'app_check_unauthorized',
        messageHi: 'HTTP 401 (Authentication / App Check त्रुटि): सुरक्षा टोकन मान्य नहीं हुआ। पेज रीलोड कर पुनः प्रयास करें।'
      };
    }
    if (status === 403) {
      return {
        error: 'permission_or_app_check_denied',
        messageHi: 'HTTP 403 (Permission / App Check त्रुटि): सर्वर अनुमति या App Check सत्यापन अस्वीकृत हुआ।'
      };
    }
    if (status === 404) {
      return {
        error: 'endpoint_or_model_not_found',
        messageHi: 'HTTP 404 (गलत Endpoint या Model त्रुटि): चयनित AI सेवा या मॉडल उपलब्ध नहीं है।'
      };
    }
    if (status === 429) {
      return {
        error: 'quota_rate_limit',
        messageHi: 'HTTP 429 (API Quota / Rate Limit): बहुत अधिक अनुरोध आए हैं। कृपया कुछ सेकंड रुककर पुनः प्रयास करें।'
      };
    }
    if (status >= 500) {
      return {
        error: 'backend_server_error',
        messageHi: 'HTTP ' + status + ' (Backend Server त्रुटि): AI सर्वर अस्थायी रूप से अनुपलब्ध है। कृपया पुनः प्रयास करें।'
      };
    }
    return {
      error: 'server_ai_error',
      messageHi: 'HTTP ' + status + ': AI सेवा से उत्तर प्राप्त नहीं हो सका। कृपया पुनः प्रयास करें।'
    };
  }

  /**
   * Server-side-only Web AI Veterinary request helper:
   * - Blocks direct client calls to generativelanguage.googleapis.com or client-side API keys.
   * - Sends X-Firebase-AppCheck attestation token to a secure server-side endpoint.
   * - Automatically refreshes App Check token once on HTTP 401 before surfacing diagnostic error.
   * - Never claims usedGoogleSearch=true when verified sources list is empty.
   */
  async function requestServerSideVetAdvice(endpointUrl, payload, fetchImpl, options) {
    var fetcher = fetchImpl || (typeof fetch === 'function' ? fetch : null);
    if (!fetcher) return { ok: false, status: 0, error: 'fetch_unavailable' };
    var url = String(endpointUrl || '').trim();
    if (!url || (!/^https:\/\//i.test(url) && !/^\/api\//i.test(url))) {
      return { ok: false, status: 400, error: 'invalid_server_endpoint' };
    }
    if (/generativelanguage\.googleapis\.com/i.test(url) || /[?&]key=/i.test(url)) {
      return { ok: false, status: 403, error: 'client_side_api_key_forbidden' };
    }

    var opts = options || {};
    var tokenProvider =
      typeof opts.getToken === 'function'
        ? opts.getToken
        : function (force) {
            return opts.appCheckToken && !force ? Promise.resolve(opts.appCheckToken) : getWebAppCheckToken(force);
          };

    for (var attempt = 0; attempt < 2; attempt++) {
      var token = await tokenProvider(attempt > 0);
      if (!isValidJwtLikeToken(token)) {
        return {
          ok: false,
          status: 401,
          error: 'missing_app_check_token',
          message: 'Firebase App Check token is required for AI Veterinary requests.',
          messageHi: 'HTTP 401 (App Check टोकन अनुपलब्ध): AI सेवा के लिए वैध Firebase App Check टोकन आवश्यक है।'
        };
      }
      var headers = buildFirestoreRequestHeaders({ 'Content-Type': 'application/json' }, token);
      var res;
      try {
        res = await fetcher(url, {
          method: 'POST',
          headers: headers,
          body: JSON.stringify(payload || {}),
          cache: 'no-store'
        });
      } catch (networkErr) {
        return {
          ok: false,
          status: 0,
          error: 'network_error',
          message: networkErr && networkErr.message ? String(networkErr.message) : 'Network connection failed',
          messageHi: 'Network Error: इंटरनेट कनेक्शन नहीं मिल रहा है। कृपया नेटवर्क जाँचकर पुनः प्रयास करें।'
        };
      }

      if (res.status === 401 && attempt === 0) {
        continue;
      }

      if (!res.ok) {
        var classified = classifyWebAiHttpError(res.status);
        return {
          ok: false,
          status: res.status,
          error: classified.error,
          messageHi: classified.messageHi
        };
      }

      var data = await res.json();
      var parsedSources = parseGroundedVetSources(data.sources, data.retrievedDate);
      return {
        ok: true,
        status: res.status,
        text: String(data.text || '').trim(),
        modelUsed: String(data.modelUsed || 'gemini-3.8-flash'),
        usedFallbackModel: Boolean(data.usedFallbackModel),
        usedGoogleSearch: Boolean(data.usedGoogleSearch) && parsedSources.length > 0,
        sources: parsedSources
      };
    }

    var finalAuth = classifyWebAiHttpError(401);
    return { ok: false, status: 401, error: finalAuth.error, messageHi: finalAuth.messageHi };
  }

  var I18N = {
    hi: {
      homePageTitle: 'जय भोले गौशाला समिति | आधिकारिक डिजिटल पोर्टल',
      pageTitlePrefix: 'संपूर्ण डिजिटल गौ प्रोफ़ाइल',
      toolbarBrand: 'जय भोले गौशाला समिति',
      backHomeNav: '← होम डैशबोर्ड',
      btnGoHome: 'होम डैशबोर्ड पर जाएं',
      homePortalTag: 'आधिकारिक डिजिटल गौशाला पोर्टल',
      homeTitle: 'जय भोले गौशाला समिति',
      homeSloganPrimary: 'महादेव की कृपा, गौमाता की सेवा।',
      homeSloganSecondary: 'बेसहारा गौवंश का सहारा बनना ही हमारा संकल्प है।',
      homePillarText: 'गौ सेवा • जीव रक्षा • समाज सेवा',
      homeLocationBadge: 'मेहदोरा, पोरसा, मुरैना (म. प्र.)',
      homeLookupKicker: 'डिजिटल गौ प्रोफ़ाइल खोजें',
      homeLookupHeading: 'पशु पहचान क्रमांक (Animal ID) से पूरा विवरण देखें',
      homeLookupDesc: 'यदि आपके पास गौशाला द्वारा जारी पशु पहचान क्रमांक है (जैसे JBGS-G-357), तो नीचे दर्ज करके सीधे गौमाता की पूरी फोटो, स्वास्थ्य, टीकाकरण व चारा प्रोफ़ाइल देखें।',
      homeLookupInputLabel: 'पशु पहचान क्रमांक',
      homeLookupPlaceholder: 'उदाहरण: JBGS-G-357',
      lookupSubmitText: 'गौ प्रोफ़ाइल देखें',
      lookupInvalidMsg: 'कृपया वैध पशु पहचान क्रमांक दर्ज करें (जैसे JBGS-G-357 — केवल अक्षर, अंक, - या _)।',
      homePhotoTitle: 'गौमाता की सेवा एवं संरक्षण',
      homePhotoTag: 'QR सत्यापित',
      featCard1Title: 'संपूर्ण डिजिटल गौ प्रोफ़ाइल',
      featCard1Desc: 'प्रत्येक पंजीकृत गौवंश की बड़ी फोटो, नस्ल, आयु, वज़न, शेड, स्वास्थ्य, बीमारी, उपचार, टीकाकरण और चारा विवरण एक साथ।',
      featCard2Title: 'गौ सेवा, आश्रय एवं उपचार',
      featCard2Desc: 'बेसहारा और जरूरतमंद गौवंश के लिए सुरक्षित आश्रय, स्वच्छ चारा-पानी, नियमित पशु चिकित्सा जांच एवं संवेदनशील देखभाल की व्यवस्था।',
      featCard3Title: 'पारदर्शी और सुरक्षित रिकॉर्ड',
      featCard3Desc: 'केवल एडमिन द्वारा स्वीकृत सार्वजनिक विवरण ही ऑनलाइन प्रदर्शित होते हैं, जबकि गौशाला का निजी व आंतरिक डेटा पूर्णतः सुरक्षित रहता है।',
      guideKicker: 'QR सत्यापन प्रक्रिया',
      guideHeading: 'Google Lens या QR स्कैनर से गौ प्रोफ़ाइल कैसे देखें?',
      step1Title: 'आधिकारिक QR स्कैन करें',
      step1Desc: 'गौवंश के टैग या कार्ड पर छपे QR कोड को Google Lens या किसी भी मोबाइल कैमरे से स्कैन करें।',
      step2Title: 'पूरी प्रोफ़ाइल तुरंत खुलेगी',
      step2Desc: '/cattle/Animal-ID लिंक पर जाते ही गौमाता की बड़ी फोटो, पहचान, स्वास्थ्य, उपचार और चारा रिकॉर्ड दिखाई देगा।',
      step3Title: 'प्रिंट, PDF या शेयर करें',
      step3Desc: 'गौ प्रोफ़ाइल को सीधे प्रिंट करें, PDF के रूप में सहेजें या WhatsApp पर साझा करें।',
      homeFooterOrg: 'जय भोले गौशाला समिति',
      homeFooterAddress: 'ग्राम – मेहदोरा, विकासखंड – पोरसा, जिला – मुरैना, मध्य प्रदेश, भारत।',
      homeFooterTag: 'सुरक्षित डिजिटल गौवंश पहचान एवं प्रबंधन पोर्टल',
      cardTitleSub: 'संपूर्ण डिजिटल गौ प्रोफ़ाइल • Official Digital Cattle Profile',
      chipKicker: 'पशु पहचान क्रमांक',
      verifiedText: 'सत्यापित सार्वजनिक गौ रिकॉर्ड (एडमिन स्वीकृत)',
      photoPlaceholderNotice: 'गौमाता की वास्तविक फोटो अभी अपलोड नहीं की गई है',
      photoZoomHint: 'पूरा फोटो देखने के लिए टैप करें',
      qrLabel: 'सत्यापन QR कोड',
      qrHint: 'Google Lens या किसी भी QR स्कैनर से सीधे यह प्रोफ़ाइल खोलें।',
      secIdentity: 'गौवंश संपूर्ण पहचान विवरण',
      lblAnimalCode: 'यूनिक आईडी (Unique ID)',
      lblCategory: 'पशु प्रकार (Category)',
      lblBreed: 'नस्ल (Breed)',
      lblAgeDob: 'आयु / जन्म तिथि',
      lblSex: 'लिंग (Sex)',
      lblColour: 'रंग (Colour)',
      lblWeight: 'वज़न (Weight)',
      lblEntryDate: 'पंजीकरण / प्रवेश तिथि',
      lblShedNumber: 'शेड क्रमांक (Shed No.)',
      lblGoshalaFull: 'गौशाला नाम एवं पता',
      secHealth: 'स्वास्थ्य, टीकाकरण, बीमारी एवं उपचार रिकॉर्ड',
      lblHealthStatus: 'वर्तमान स्वास्थ्य स्थिति',
      lblLastCheckup: 'अंतिम स्वास्थ्य जांच',
      lblVaccination: 'टीकाकरण विवरण (Vaccination)',
      lblHealthTimeline: 'बीमारी, उपचार एवं चिकित्सा इतिहास',
      healthHistoryEmpty: 'अभी कोई अतिरिक्त बीमारी, टीकाकरण या उपचार इतिहास दर्ज नहीं है।',
      lblMedicine: 'दवा / उपचार',
      lblVetName: 'पशु चिकित्सक',
      lblFollowUp: 'अगली जांच',
      lblWeightRecorded: 'दर्ज वज़न',
      secFeed: 'चारा, दाना एवं दैनिक देखभाल रिकॉर्ड',
      feedDatePrefix: 'दिनांक: ',
      lblGreenFodder: 'हरा चारा',
      lblDryFodder: 'सूखा चारा / भूसा',
      lblConcentrate: 'दाना / खली',
      lblWaterLiters: 'स्वच्छ पानी',
      lblShedCleaned: 'शेड स्वच्छता',
      shedCleanedYes: 'पूर्ण ✓',
      shedCleanedNo: 'प्रतीक्षारत',
      feedEmptyMsg: 'चारा व दैनिक देखभाल का नवीनतम रिकॉर्ड अभी उपलब्ध नहीं है।',
      secCare: 'विशेष पहचान, गौ-सेवा एवं गौशाला विवरण',
      lblIdentMarks: 'पहचान चिन्ह / विशेष देखभाल जानकारी',
      lblSponsorship: 'गौ-सेवा / गोद सहायता (Sponsorship)',
      sponsorAvailableYes: 'गोद सेवा के लिए उपलब्ध',
      sponsorMonthlyFormat: '₹{amount} / माह (गौ-सेवा सहायता उपलब्ध)',
      sponsorNotAvailable: 'वर्तमान में सामान्य गौशाला देखभाल में',
      sponsorBadgeText: 'गौ-सेवा उपलब्ध',
      unitKg: 'किग्रा',
      unitLiters: 'लीटर',
      footerVerified: 'जय भोले गौशाला समिति — सुरक्षित डिजिटल गौवंश पहचान प्रणाली',
      btnPrint: 'प्रिंट करें',
      btnPdf: 'PDF डाउनलोड करें',
      btnWhatsapp: 'WhatsApp पर शेयर करें',
      btnRetry: 'पुनः प्रयास करें',
      printNote: 'PDF सहेजने के लिए प्रिंट डायलॉग में “Save as PDF” चुनें।',
      offlineBanner: 'इंटरनेट कनेक्शन उपलब्ध नहीं है। कृपया नेटवर्क जाँचकर पुनः प्रयास करें।',
      loadingTitle: 'गौमाता का पूरा विवरण लोड हो रहा है...',
      loadingSubtitle: 'जय भोले गौशाला समिति के आधिकारिक डेटाबेस से फोटो और संपूर्ण रिकॉर्ड प्राप्त किया जा रहा है।',
      notRecorded: 'रिकॉर्ड उपलब्ध नहीं',
      errInvalidTitle: 'अमान्य QR कोड लिंक',
      errInvalidBody: 'यह लिंक किसी वैध गौ पहचान क्रमांक (जैसे /cattle/JBGS-G-357) की ओर संकेत नहीं करता। कृपया गौशाला के आधिकारिक QR कोड को पुनः स्कैन करें या होम डैशबोर्ड पर जाएं।',
      errNotFoundTitle: 'पेज उपलब्ध नहीं है',
      errNotFoundBody: 'आप जिस वेब पते को खोलने का प्रयास कर रहे हैं वह उपलब्ध नहीं है। कृपया जय भोले गौशाला समिति के मुख्य होम डैशबोर्ड पर जाएं।',
      errCattleNotFoundTitle: 'गौ रिकॉर्ड डेटाबेस में नहीं मिला',
      errCattleNotFoundBody: 'पशु पहचान क्रमांक "{code}" का सार्वजनिक रिकॉर्ड अभी डेटाबेस में उपलब्ध नहीं है। यदि यह गाय अभी पंजीकृत हुई है, तो एडमिन ऐप में इसे सार्वजनिक स्वीकृति (Public Approved) देकर सिंक करें।',
      errPrivateTitle: 'प्रोफ़ाइल सार्वजनिक रूप से उपलब्ध नहीं है',
      errPrivateBody: 'पशु पहचान क्रमांक "{code}" का रिकॉर्ड अभी एडमिन द्वारा सार्वजनिक प्रदर्शन के लिए स्वीकृत नहीं है।',
      errOfflineTitle: 'इंटरनेट कनेक्शन नहीं है',
      errOfflineBody: 'गौ प्रोफ़ाइल देखने के लिए इंटरनेट कनेक्शन आवश्यक है। नेटवर्क चालू करके पुनः प्रयास करें।',
      errGeneralTitle: 'डेटा लोड करने में समस्या',
      errGeneralBody: 'सर्वर से गौ विवरण प्राप्त नहीं हो सका। कृपया कुछ समय बाद पुनः प्रयास करें।',
      errAppCheckTitle: 'सुरक्षा सत्यापन (App Check) आवश्यक है',
      errAppCheckBody: 'फ़ायरबेस App Check / reCAPTCHA सत्यापन पूरा नहीं हो सका। कृपया पेज रीलोड करें या पुनः प्रयास करें।',
      categoryMap: { COW: 'गाय (Cow)', BULL: 'नंदी / बैल (Bull)', CALF: 'बछड़ा / बछिया (Calf)' },
      sexMap: { FEMALE: 'मादा (Female)', MALE: 'नर (Male)' },
      healthMap: {
        HEALTHY: 'स्वस्थ (Healthy)',
        SICK: 'अस्वस्थ / बीमारी (Needs Care)',
        UNDER_TREATMENT: 'उपचाराधीन (Under Treatment)',
        RECOVERING: 'सुधार पर (Recovering)'
      },
      recordTypeMap: {
        VACCINATION: 'टीकाकरण',
        TREATMENT: 'बीमारी / उपचार',
        VET_VISIT: 'चिकित्सा जांच',
        WEIGHT_CHECK: 'वज़न जांच'
      },
      navDonateText: 'दान करें',
      homeDonateCtaText: 'गौ सेवा हेतु ऑनलाइन दान करें',
      donPortalBadge: 'आधिकारिक गौ सेवा दान पोर्टल',
      donHeroTitle: 'जय भोले गौशाला समिति — ऑनलाइन दान',
      donHeroSub: 'आपका प्रत्येक योगदान निराश्रित गौवंश के चारे, औषधि व संरक्षण में समर्पित है।',
      donTrustPill: 'पारदर्शी व सत्यापित दान प्रणाली • डिजिटल रसीद सहित',
      donPolicyChip: 'सफल सत्यापन के बाद ही रसीद जारी',
      donAmountHeading: '1. दान राशि चुनें (₹)',
      donAmountLabel: 'कस्टम दान राशि (₹) *',
      donAnonymousLabel: 'गुप्त दान करें (रसीद पर नाम गोपनीय रहेगा)',
      donNameLabel: 'दानदाता का नाम (वैकल्पिक)',
      donPhoneLabel: 'मोबाइल नंबर (वैकल्पिक)',
      donEmailLabel: 'ईमेल पता (वैकल्पिक)',
      donCityLabel: 'शहर / गाँव',
      donPurposeLabel: 'दान का उद्देश्य',
      donModeHeading: '2. भुगतान माध्यम',
      donModeUpiBtn: 'UPI / QR कोड',
      donModeRazorpayBtn: 'ऑनलाइन गेटवे (Razorpay)',
      donCopyUpi: 'UPI कॉपी करें',
      donCopyUpiDone: 'UPI कॉपी हो गई',
      donUpiOpenApp: 'UPI ऐप से भुगतान करें',
      donQrDownload: 'QR डाउनलोड',
      donQrShare: 'QR शेयर करें',
      donPaymentsPaused: 'गौशाला द्वारा ऑनलाइन दान भुगतान सुविधा अस्थायी रूप से बंद की गई है। कृपया कुछ समय बाद पुनः प्रयास करें।',
      donBankHeading: 'आधिकारिक बैंक खाता विवरण (NEFT / IMPS)',
      donBankHolderLbl: 'खाता धारक',
      donBankNameLbl: 'बैंक का नाम',
      donBankAccLbl: 'खाता संख्या',
      donBankIfscLbl: 'IFSC कोड',
      donBankBranchLbl: 'बैंक शाखा',
      donCopyAcc: 'खाता सं. कॉपी',
      donCopyIfsc: 'IFSC कॉपी',
      donUpiNoticeConfigured: 'भुगतान सुरक्षा: Static UPI QR भुगतान Gateway/Webhook से स्वतः सत्यापित नहीं होते। भुगतान के बाद नीचे वास्तविक UTR संख्या दर्ज करें — Admin Bank/UPI Statement से मिलान के बाद ही भुगतान Verified होगा और रसीद बनेगी।',
      donUpiNoticeMissing: 'गौशाला द्वारा आधिकारिक UPI ID या QR कोड अभी सर्वर पर सेट नहीं किया गया है। कृपया गौशाला प्रबंधन से संपर्क करें।',
      donUtrLabel: 'UPI / बैंक UTR संदर्भ संख्या *',
      donRazorpayNotice: 'ऑनलाइन गेटवे भुगतान केवल सर्वर-सत्यापित ऑर्डर व Razorpay HMAC/Webhook से ही पूर्ण माना जाता है।',
      donCheckStatusBtn: 'सर्वर से स्थिति जाँचें',
      donCancelOrderBtn: 'भुगतान रद्द करें',
      donDynamicQrCaption: 'इस ऑर्डर के लिए डायनामिक Razorpay QR तैयार है — स्कैन कर भुगतान करें।',
      donConfirmKicker: 'भुगतान पुष्टि',
      donConfirmTitle: 'भुगतान से पहले विवरण की पुष्टि करें',
      donConfirmNote: 'सर्वर सत्यापन (Webhook / HMAC + API जाँच) के बाद ही आधिकारिक रसीद जारी होगी। रद्द या असफल भुगतान पर रसीद नहीं बनेगी।',
      donConfirmBackBtn: 'वापस जाएं / बदलें',
      donConfirmProceedBtn: 'पुष्टि करें व भुगतान करें',
      donCancelledMsg: 'दाता द्वारा भुगतान रद्द किया गया (CANCELLED)।',
      donSubmitText: 'दान विवरण सुरक्षित दर्ज करें',
      donSubmitRazorpayText: 'समीक्षा करें व Razorpay से भुगतान करें',
      donPendingTitle: 'दान दर्ज — सत्यापन प्रतीक्षारत',
      donPendingBody: 'आपका दान अनुरोध PENDING_VERIFICATION स्थिति में दर्ज हुआ है। भुगतान सत्यापन पूर्ण (VERIFIED_SUCCESS) होने के बाद ही PDF रसीद और WhatsApp शेयर सक्रिय होगा।',
      donPendingRcptLbl: 'संदर्भ / रसीद संख्या',
      rcptGoshalaTitle: 'जय भोले गौशाला समिति',
      rcptSubTitle: 'आधिकारिक सत्यापित दान रसीद',
      rcptLblNo: 'रसीद संख्या',
      rcptLblDate: 'तिथि',
      rcptLblDonor: 'दानदाता',
      rcptLblAmount: 'राशि',
      rcptLblRef: 'Payment / Order ID',
      rcptPrintBtn: 'PDF / प्रिंट रसीद',
      rcptWhatsappBtn: 'WhatsApp रसीद',
      navPrivacyText: 'गोपनीयता नीति',
      homePrivacyLinkText: 'गोपनीयता नीति (Privacy Policy)',
      navTermsText: 'सेवा की शर्तें',
      homeHomeLinkText: 'होमपेज (Homepage)',
      homeTermsLinkText: 'सेवा की शर्तें (Terms of Service)',
      navDeleteAccountText: 'खाता हटाएँ',
      homeDeleteAccountLinkText: 'खाता हटाएँ (Delete Account)',
      siteFooterMeta: 'जय भोले गौशाला समिति • पंजीयन क्रमांक: 2404',
      delPageTitle: 'मेरा खाता हटाएँ | जय भोले गौशाला समिति',
      delPortalBadge: 'सुरक्षित खाता विलोपन • Secure Account Deletion',
      delHeroTitle: 'जय भोले गौशाला समिति — मेरा खाता हटाएँ',
      delHeroSub: 'बिना Android ऐप इंस्टॉल किए सीधे इस वेब पेज से अपना PUBLIC या STAFF खाता सुरक्षित रूप से हटाएँ।',
      delTrustPill: 'Firebase Auth + App Check पुनः सत्यापन आवश्यक',
      delDeletedHeading: 'क्या स्थायी रूप से हटाया जाएगा',
      delPreservedHeading: 'क्या सुरक्षित रखा जाएगा',
      delPhaseNotice: 'चरण 1 नियम: केवल PUBLIC और STAFF उपयोगकर्ता ही स्वयं खाता हटा सकते हैं। ADMIN खातों का विलोपन व स्वामित्व हस्तांतरण सुरक्षा कारणों से अभी उपलब्ध नहीं है।',
      delSignedOutTitle: '1. अपने खाते में साइन-इन करें',
      delSignedOutDesc: 'खाता हटाने के लिए कृपया उसी Google या ईमेल/पासवर्ड खाते से साइन-इन करें जिसे आप हटाना चाहते हैं।',
      delGoogleSignInBtn: 'Google से साइन-इन करें',
      delOrDividerText: 'या ईमेल व पासवर्ड से लॉगिन करें',
      delEmailLabel: 'ईमेल पता *',
      delPasswordLabel: 'पासवर्ड *',
      delEmailSignInBtn: 'ईमेल और पासवर्ड से साइन-इन करें',
      delUserBadgeTitle: 'सक्रिय खाता',
      delSignOutBtn: 'साइन-आउट',
      delAdminBlockedTitle: 'ADMIN खाता विलोपन चरण 1 में बंद है',
      delAdminBlockedBody: 'प्रशासक (ADMIN) खातों को हटाना और स्वामित्व हस्तांतरण सुरक्षा कारणों से चरण 1 में अनुमत नहीं है। केवल PUBLIC और STAFF खाते स्वयं हटाए जा सकते हैं।',
      delReauthHeading: '2. ताज़ा पुनः सत्यापन (Fresh Re-authentication)',
      delReauthDesc: 'सुरक्षा के लिए अंतिम विलोपन से ठीक पहले अपनी पहचान दोबारा सत्यापित करें (लॉगिन आयु 5 मिनट से कम होनी चाहिए)।',
      delReauthVerifiedText: 'पहचान अभी पुनः सत्यापित हो गई ✓ — नीचे अंतिम पुष्टि करें।',
      delReauthPasswordLabel: 'वर्तमान पासवर्ड दोबारा दर्ज करें *',
      delReauthPasswordBtn: 'पासवर्ड पुनः सत्यापित करें',
      delReauthGoogleBtn: 'Google से अभी पुनः सत्यापन करें',
      delConfirmWarningTitle: '3. अंतिम चेतावनी — यह कार्रवाई वापस नहीं ली जा सकती',
      delConfirmWarningBody: 'बटन दबाने पर आपका Firebase खाता और व्यक्तिगत प्रोफ़ाइल हमेशा के लिए हटा दिए जाएंगे। पुराने दान, रसीदें, भुगतान व गौवंश रिकॉर्ड सुरक्षित रहेंगे।',
      delConfirmCheckLabel: 'मैं समझता/समझती हूँ कि मेरा खाता स्थायी रूप से हटा दिया जाएगा।',
      delExecuteBtn: 'हाँ, मेरा खाता स्थायी रूप से हटाएँ',
      delDeletingText: 'खाता हटाया जा रहा है...',
      delRetryBtn: 'पुनः प्रयास करें',
      delResetFlowBtn: 'दूसरे खाते से लॉगिन करें',
      delOutcomeHomeBtn: 'होम डैशबोर्ड पर जाएं',
      privacyPageTitle: 'गोपनीयता नीति | जय भोले गौशाला समिति',
      privacyPortalBadge: 'आधिकारिक गोपनीयता नीति • Official Privacy Policy',
      privacyHeroTitle: 'जय भोले गौशाला समिति — गोपनीयता नीति',
      privacyHeroSub: 'Android ऐप और वेब पोर्टल में डेटा संग्रह, उपयोग, सुरक्षा और गोपनीयता की संपूर्ण जानकारी।',
      privacyLangHint: 'भाषा चुनें (Choose Language): ऊपर या यहाँ से हिन्दी और English दोनों में नीति पढ़ें।',
      termsPageTitle: 'सेवा की शर्तें | जय भोले गौशाला समिति',
      termsPortalBadge: 'आधिकारिक सेवा की शर्तें • Terms of Service',
      termsHeroTitle: 'जय भोले गौशाला समिति — सेवा की शर्तें',
      termsHeroSub: 'Android ऐप और आधिकारिक वेब पोर्टल के उपयोग, दान, गौदत्तक योजना, AI सहायक एवं उपयोगकर्ता जिम्मेदारियों की नियम-शर्तें।',
      termsLangHint: 'भाषा चुनें (Choose Language): नीचे हिन्दी या English में सेवा की शर्तें पढ़ें।'
    },
    en: {
      homePageTitle: 'Jay Bhole Gosala Samiti | Official Digital Portal',
      pageTitlePrefix: 'Digital Cattle Profile',
      toolbarBrand: 'Jay Bhole Gosala Samiti',
      backHomeNav: '← Home Dashboard',
      btnGoHome: 'Go to Home Dashboard',
      homePortalTag: 'Official Digital Goshala Portal',
      homeTitle: 'Jay Bhole Gosala Samiti',
      homeSloganPrimary: 'Grace of Mahadev, Service to Gaumata.',
      homeSloganSecondary: 'Supporting destitute cattle is our solemn pledge.',
      homePillarText: 'Cow Care • Animal Protection • Social Service',
      homeLocationBadge: 'Mehdora, Porsa, Morena (M.P.)',
      homeLookupKicker: 'Digital Cattle Profile Lookup',
      homeLookupHeading: 'Open Complete Cattle Profile by Animal ID',
      homeLookupDesc: 'Enter an official Animal ID issued by the Goshala (for example JBGS-G-357) to view the full photo, identity, health, vaccination, treatment, and fodder details.',
      homeLookupInputLabel: 'Animal ID',
      homeLookupPlaceholder: 'Example: JBGS-G-357',
      lookupSubmitText: 'View Profile',
      lookupInvalidMsg: 'Please enter a valid Animal ID (for example JBGS-G-357 — letters, numbers, hyphens, or underscores only).',
      homePhotoTitle: 'Cattle Care & Protection',
      homePhotoTag: 'QR Verified',
      featCard1Title: 'Complete Digital Cattle Profile',
      featCard1Desc: 'View every registered animal’s full photo, breed, age, weight, shed, health status, illness/treatment history, vaccination, and daily fodder details.',
      featCard2Title: 'Shelter, Care & Veterinary Support',
      featCard2Desc: 'Safe shelter, clean fodder and water, routine veterinary checkups, and compassionate care for rescued and destitute cattle.',
      featCard3Title: 'Transparent & Secure Records',
      featCard3Desc: 'Only Admin-approved public records appear online, while internal Goshala management and private staff data remain fully protected.',
      guideKicker: 'How QR Verification Works',
      guideHeading: 'How to Open a Cattle Profile via Google Lens?',
      step1Title: 'Scan the Official QR Code',
      step1Desc: 'Scan the QR code printed on the animal tag or ID card using Google Lens or any mobile camera.',
      step2Title: 'Full Profile Opens Instantly',
      step2Desc: 'The /cattle/Animal-ID link displays the full photo, identity details, health/treatment timeline, and daily fodder record.',
      step3Title: 'Print, Save PDF, or Share',
      step3Desc: 'Print the cattle profile directly, save it as a PDF, or share the verified link on WhatsApp.',
      homeFooterOrg: 'Jay Bhole Gosala Samiti',
      homeFooterAddress: 'Village – Mehdora, Block – Porsa, District – Morena, Madhya Pradesh, India.',
      homeFooterTag: 'Verified Digital Cattle Identity & Management Portal',
      cardTitleSub: 'Official Digital Cattle Profile • संपूर्ण डिजिटल गौ प्रोफ़ाइल',
      chipKicker: 'Unique Animal ID',
      verifiedText: 'Verified Public Cow Record (Admin Approved)',
      photoPlaceholderNotice: 'Real cow photo has not been uploaded yet',
      photoZoomHint: 'Tap to view full photo',
      qrLabel: 'Verification QR Code',
      qrHint: 'Scan with Google Lens or any QR scanner to open this full profile.',
      secIdentity: 'Complete Animal Identity Details',
      lblAnimalCode: 'Unique ID',
      lblCategory: 'Animal Category',
      lblBreed: 'Breed',
      lblAgeDob: 'Age / Birth Date',
      lblSex: 'Sex',
      lblColour: 'Colour',
      lblWeight: 'Weight',
      lblEntryDate: 'Registration / Entry Date',
      lblShedNumber: 'Shed Number',
      lblGoshalaFull: 'Goshala Name & Address',
      secHealth: 'Health, Vaccination, Illness & Treatment Record',
      lblHealthStatus: 'Current Health Status',
      lblLastCheckup: 'Last Health Checkup',
      lblVaccination: 'Vaccination Summary',
      lblHealthTimeline: 'Illness, Treatment & Veterinary History',
      healthHistoryEmpty: 'No additional illness, vaccination, or treatment history recorded yet.',
      lblMedicine: 'Medicine / Treatment',
      lblVetName: 'Veterinarian',
      lblFollowUp: 'Next Follow-up',
      lblWeightRecorded: 'Recorded Weight',
      secFeed: 'Fodder, Feed & Daily Care Record',
      feedDatePrefix: 'Date: ',
      lblGreenFodder: 'Green Fodder',
      lblDryFodder: 'Dry Fodder / Bhusa',
      lblConcentrate: 'Concentrate / Khali',
      lblWaterLiters: 'Clean Water',
      lblShedCleaned: 'Shed Hygiene',
      shedCleanedYes: 'Cleaned ✓',
      shedCleanedNo: 'Pending',
      feedEmptyMsg: 'Latest fodder and daily care record is not available yet.',
      secCare: 'Identification Marks, Sponsorship & Goshala Details',
      lblIdentMarks: 'Identification Marks & Special Care',
      lblSponsorship: 'Gau-Seva Sponsorship',
      sponsorAvailableYes: 'Available for Sponsorship',
      sponsorMonthlyFormat: '₹{amount} / month (Available for Gau-Seva Sponsorship)',
      sponsorNotAvailable: 'Currently under regular Goshala care',
      sponsorBadgeText: 'Sponsorship Open',
      unitKg: 'kg',
      unitLiters: 'L',
      footerVerified: 'Jay Bhole Gosala Samiti — Verified Digital Cattle Identity System',
      btnPrint: 'Print Profile',
      btnPdf: 'Download PDF',
      btnWhatsapp: 'Share on WhatsApp',
      btnRetry: 'Retry',
      printNote: 'Select "Save as PDF" in the print dialog to download this Cattle Profile as a PDF.',
      offlineBanner: 'You appear to be offline. Please check your internet connection and retry.',
      loadingTitle: 'Loading Cattle Profile...',
      loadingSubtitle: 'Fetching verified photo and complete details from Jay Bhole Gosala Samiti database.',
      notRecorded: 'Not recorded',
      errInvalidTitle: 'Invalid QR Code URL',
      errInvalidBody: 'This link does not contain a valid Animal ID (for example /cattle/JBGS-G-357). Please scan an official Goshala QR code or return to the Home Dashboard.',
      errNotFoundTitle: 'Page Not Found',
      errNotFoundBody: 'The page you requested does not exist. Please return to the Jay Bhole Gosala Samiti Home Dashboard.',
      errCattleNotFoundTitle: 'Cattle Record Not Found',
      errCattleNotFoundBody: 'No public profile was found in the database for Animal ID "{code}". If this animal was recently registered, please approve it for public display in the Admin app.',
      errPrivateTitle: 'Profile Not Publicly Approved',
      errPrivateBody: 'Animal ID "{code}" is not currently approved by the Goshala Admin for public display.',
      errOfflineTitle: 'No Internet Connection',
      errOfflineBody: 'An active internet connection is required to view this Cattle Profile. Please reconnect and try again.',
      errGeneralTitle: 'Unable to Load Record',
      errGeneralBody: 'Could not fetch this Cattle Profile right now. Please try again in a moment.',
      errAppCheckTitle: 'Security Verification (App Check) Required',
      errAppCheckBody: 'Firebase App Check / reCAPTCHA verification did not complete. Please refresh the page or retry.',
      categoryMap: { COW: 'Cow', BULL: 'Bull', CALF: 'Calf' },
      sexMap: { FEMALE: 'Female', MALE: 'Male' },
      healthMap: {
        HEALTHY: 'Healthy',
        SICK: 'Sick / Needs Care',
        UNDER_TREATMENT: 'Under Treatment',
        RECOVERING: 'Recovering'
      },
      recordTypeMap: {
        VACCINATION: 'Vaccination',
        TREATMENT: 'Illness / Treatment',
        VET_VISIT: 'Vet Checkup',
        WEIGHT_CHECK: 'Weight Check'
      },
      navDonateText: 'Donate',
      homeDonateCtaText: 'Donate Online for Gau Seva',
      donPortalBadge: 'Official Gau Seva Donation Portal',
      donHeroTitle: 'Jay Bhole Gosala Samiti — Online Donation',
      donHeroSub: 'Every contribution directly supports fodder, veterinary care, and shelter for rescued cattle.',
      donTrustPill: 'Transparent & Verified Donations • Digital Receipt',
      donPolicyChip: 'Receipt unlocks only after VERIFIED_SUCCESS',
      donAmountHeading: '1. Select Donation Amount (₹)',
      donAmountLabel: 'Custom Amount (₹) *',
      donAnonymousLabel: 'Donate Anonymously (Hide donor name on receipt)',
      donNameLabel: 'Donor Name (Optional)',
      donPhoneLabel: 'Mobile Number (Optional)',
      donEmailLabel: 'Email Address (Optional)',
      donCityLabel: 'City / Village',
      donPurposeLabel: 'Donation Purpose',
      donModeHeading: '2. Payment Method',
      donModeUpiBtn: 'UPI / QR Code',
      donModeRazorpayBtn: 'Online Gateway (Razorpay)',
      donCopyUpi: 'Copy UPI',
      donCopyUpiDone: 'UPI Copied',
      donUpiOpenApp: 'Open in UPI App',
      donQrDownload: 'Download QR',
      donQrShare: 'Share QR',
      donPaymentsPaused: 'Online donation payments are temporarily paused by Admin. Please check back later.',
      donBankHeading: 'Official Bank Account Details (NEFT / IMPS)',
      donBankHolderLbl: 'Account Holder',
      donBankNameLbl: 'Bank Name',
      donBankAccLbl: 'Account Number',
      donBankIfscLbl: 'IFSC Code',
      donBankBranchLbl: 'Branch',
      donCopyAcc: 'Copy A/C',
      donCopyIfsc: 'Copy IFSC',
      donUpiNoticeConfigured: 'Payment Security: Static UPI QR payments cannot auto-verify via Gateway/Webhook. Enter your real UTR below after paying — Admin verifies against Bank/UPI Statement before unlocking receipt.',
      donUpiNoticeMissing: 'Official Goshala UPI ID or QR Code is not configured yet. Please contact the Goshala team.',
      donUtrLabel: 'UPI / Bank UTR Reference *',
      donRazorpayNotice: 'Gateway payments are verified strictly via server-side order creation and Razorpay HMAC / webhook verification.',
      donCheckStatusBtn: 'Check Server Status',
      donCancelOrderBtn: 'Cancel Payment',
      donDynamicQrCaption: 'Dynamic Razorpay QR generated for this order — scan to pay.',
      donConfirmKicker: 'Confirm Donation',
      donConfirmTitle: 'Confirm Details Before Payment',
      donConfirmNote: 'Receipts unlock strictly after server verification (Webhook / HMAC + API check). Cancelled or failed attempts never unlock a receipt.',
      donConfirmBackBtn: 'Back / Edit',
      donConfirmProceedBtn: 'Confirm & Proceed',
      donCancelledMsg: 'Payment cancelled by donor (CANCELLED).',
      donSubmitText: 'Submit Donation Record',
      donSubmitRazorpayText: 'Review & Pay with Razorpay',
      donPendingTitle: 'Recorded — Verification Pending',
      donPendingBody: 'Your donation record is saved as PENDING_VERIFICATION. Digital PDF receipt and WhatsApp sharing unlock only after VERIFIED_SUCCESS.',
      donPendingRcptLbl: 'Reference / Receipt No.',
      rcptGoshalaTitle: 'Jay Bhole Gosala Samiti',
      rcptSubTitle: 'Official Verified Donation Receipt',
      rcptLblNo: 'Receipt No.',
      rcptLblDate: 'Date',
      rcptLblDonor: 'Donor',
      rcptLblAmount: 'Amount',
      rcptLblRef: 'Payment / Order ID',
      rcptPrintBtn: 'PDF / Print Receipt',
      rcptWhatsappBtn: 'WhatsApp Receipt',
      navPrivacyText: 'Privacy Policy',
      homePrivacyLinkText: 'Privacy Policy (गोपनीयता नीति)',
      navTermsText: 'Terms of Service',
      homeHomeLinkText: 'Homepage (होमपेज)',
      homeTermsLinkText: 'Terms of Service (सेवा की शर्तें)',
      navDeleteAccountText: 'Delete Account',
      homeDeleteAccountLinkText: 'Delete Account (खाता हटाएँ)',
      siteFooterMeta: 'Jay Bhole Gosala Samiti • Reg. No.: 2404',
      delPageTitle: 'Delete My Account | Jay Bhole Gosala Samiti',
      delPortalBadge: 'Secure Account Deletion • सुरक्षित खाता विलोपन',
      delHeroTitle: 'Jay Bhole Gosala Samiti — Delete My Account',
      delHeroSub: 'Permanently delete your PUBLIC or STAFF account directly from this standalone web page without needing the Android app.',
      delTrustPill: 'Firebase Auth + App Check Re-authentication Required',
      delDeletedHeading: 'What Will Be Permanently Deleted',
      delPreservedHeading: 'What Will Stay Preserved',
      delPhaseNotice: 'Phase 1 Rule: Self-service account deletion is enabled for PUBLIC and STAFF accounts only. ADMIN deletion and ownership transfer are disabled in Phase 1.',
      delSignedOutTitle: '1. Sign In to Your Account',
      delSignedOutDesc: 'Sign in using the same Google or Email/Password account you wish to permanently delete.',
      delGoogleSignInBtn: 'Sign in with Google',
      delOrDividerText: 'or sign in with Email & Password',
      delEmailLabel: 'Email Address *',
      delPasswordLabel: 'Password *',
      delEmailSignInBtn: 'Sign In with Email & Password',
      delUserBadgeTitle: 'Signed-In Account',
      delSignOutBtn: 'Sign Out',
      delAdminBlockedTitle: 'ADMIN Account Deletion Unavailable in Phase 1',
      delAdminBlockedBody: 'Self-service ADMIN account deletion and ownership transfer are deferred in Phase 1 for safety. Only PUBLIC and STAFF accounts may be self-deleted.',
      delReauthHeading: '2. Fresh Re-authentication Required',
      delReauthDesc: 'For your protection, freshly verify your identity right before deleting your account (session age must be under 5 minutes).',
      delReauthVerifiedText: 'Identity freshly re-verified ✓ — review and confirm below.',
      delReauthPasswordLabel: 'Re-enter Current Password *',
      delReauthPasswordBtn: 'Re-verify Password',
      delReauthGoogleBtn: 'Re-authenticate Now with Google',
      delConfirmWarningTitle: '3. Final Warning — This Cannot Be Undone',
      delConfirmWarningBody: 'Confirming permanently deletes your Firebase login and personal profile. Existing donations, receipts, payments, and cattle records remain preserved.',
      delConfirmCheckLabel: 'I understand my account will be permanently deleted.',
      delExecuteBtn: 'Yes, Permanently Delete My Account',
      delDeletingText: 'Deleting account...',
      delRetryBtn: 'Retry Deletion',
      delResetFlowBtn: 'Sign In to Another Account',
      delOutcomeHomeBtn: 'Go to Home Dashboard',
      privacyPageTitle: 'Privacy Policy | Jay Bhole Gosala Samiti',
      privacyPortalBadge: 'Official Privacy Policy • आधिकारिक गोपनीयता नीति',
      privacyHeroTitle: 'Jay Bhole Gosala Samiti — Privacy Policy',
      privacyHeroSub: 'Complete disclosure of data collection, usage, security, and privacy across our Android app and web portal.',
      privacyLangHint: 'Choose Language (भाषा चुनें): Read this policy in Hindi or English below.',
      termsPageTitle: 'Terms of Service | Jay Bhole Gosala Samiti',
      termsPortalBadge: 'Official Terms of Service • आधिकारिक सेवा की शर्तें',
      termsHeroTitle: 'Jay Bhole Gosala Samiti — Terms of Service',
      termsHeroSub: 'Terms governing use of the Android app and web portal, donations, cow sponsorship, AI assistant disclaimers, and user responsibilities.',
      termsLangHint: 'Choose Language (भाषा चुनें): Read the Terms of Service in Hindi or English below.'
    }
  };

  function normalizeAnimalCode(raw) {
    if (typeof raw !== 'string') return null;
    var cleaned = raw.trim().toUpperCase();
    return ANIMAL_CODE_REGEX.test(cleaned) ? cleaned : null;
  }

  /**
   * Extracts a validated, case-preserved cattleId from pathname (/cattle/<cattleId>)
   * using path splitting (e.g. pathname.split('/cattle/')[1]) or query (?id=<cattleId>).
   * Rejects empty IDs, extra path segments, path traversal, or disallowed characters.
   */
  function extractCattleIdFromPath(pathname, search) {
    var path = String(pathname || '').trim();
    if (/^\/cattle\//i.test(path)) {
      var afterPrefix = path.split(/\/cattle\//i)[1];
      if (!afterPrefix) return null;
      var withoutTrailingSlash = afterPrefix.replace(/\/$/, '');
      if (!withoutTrailingSlash || withoutTrailingSlash.indexOf('/') !== -1) {
        return null;
      }
      try {
        var decoded = decodeURIComponent(withoutTrailingSlash).trim();
        return CATTLE_ID_REGEX.test(decoded) ? decoded : null;
      } catch (_) {
        return null;
      }
    }

    if (search) {
      var params = new URLSearchParams(search);
      var candidate = params.get('id') || params.get('code');
      if (candidate) {
        var trimmed = candidate.trim();
        return CATTLE_ID_REGEX.test(trimmed) ? trimmed : null;
      }
    }
    return null;
  }

  /**
   * Extracts a validated uppercase Animal Code from pathname (/cattle/JBGS-G-357)
   * or query (?id=JBGS-G-357). Rejects malformed paths or suspicious characters.
   */
  function extractAnimalCodeFromLocation(pathname, search) {
    var cattleId = extractCattleIdFromPath(pathname, search);
    return cattleId ? normalizeAnimalCode(cattleId) : null;
  }

  /**
   * Strictly separates routes:
   * - '/' or '/index.html' (without id/code query params) -> { view: 'home', animalCode: null, cattleId: null }
   * - '/cattle/<validId>' or '/?id=<validId>'             -> { view: 'cattle', animalCode: '<CODE|null>', cattleId: '<id>' }
   * - '/cattle', '/cattle/', '/cattle/<invalid>', '/?id=' -> { view: 'invalid_qr', animalCode: null, cattleId: null }
   * - Any other path                                      -> { view: 'not_found', animalCode: null, cattleId: null }
   */
  function resolveRoute(pathname, search) {
    var path = String(pathname || '/').trim() || '/';
    var params = search ? new URLSearchParams(search) : null;
    var hasQueryId = Boolean(params && (params.has('id') || params.has('code')));

    if (/^\/donate(\/)?$/i.test(path)) {
      return { view: 'donate', animalCode: null, cattleId: null };
    }

    if (/^\/privacy(-policy)?(\/)?$/i.test(path)) {
      return { view: 'privacy', animalCode: null, cattleId: null };
    }

    if (/^\/terms(-of-service)?(\/)?$/i.test(path)) {
      return { view: 'terms', animalCode: null, cattleId: null };
    }

    if (/^\/delete-account(\/)?$/i.test(path)) {
      return { view: 'delete_account', animalCode: null, cattleId: null };
    }

    if (/^\/cattle(\/|$)/i.test(path)) {
      var cattleIdFromPath = extractCattleIdFromPath(path, '');
      if (cattleIdFromPath) {
        return {
          view: 'cattle',
          animalCode: normalizeAnimalCode(cattleIdFromPath),
          cattleId: cattleIdFromPath
        };
      }
      return { view: 'invalid_qr', animalCode: null, cattleId: null };
    }

    if (path === '/' || path.toLowerCase() === '/index.html') {
      if (hasQueryId) {
        var cattleIdFromQuery = extractCattleIdFromPath('/', search);
        if (cattleIdFromQuery) {
          return {
            view: 'cattle',
            animalCode: normalizeAnimalCode(cattleIdFromQuery),
            cattleId: cattleIdFromQuery
          };
        }
        return { view: 'invalid_qr', animalCode: null, cattleId: null };
      }
      return { view: 'home', animalCode: null, cattleId: null };
    }

    return { view: 'not_found', animalCode: null, cattleId: null };
  }

  function buildFirestoreDocumentsBaseUrl() {
    return (
      'https://firestore.googleapis.com/v1/projects/' +
      encodeURIComponent(FIREBASE_PROJECT_ID) +
      '/databases/' +
      encodeURIComponent(FIRESTORE_DATABASE_ID) +
      '/documents'
    );
  }

  function buildFirestoreDocumentUrl(animalCode) {
    var code = normalizeAnimalCode(animalCode);
    if (!code) throw new Error('Invalid animal code');
    return buildFirestoreDocumentsBaseUrl() + '/publicCattleCards/' + encodeURIComponent(code);
  }

  function buildCattleDocumentUrl(cattleId) {
    var cleanId = String(cattleId || '').trim();
    if (!CATTLE_ID_REGEX.test(cleanId)) {
      throw new Error('Invalid cattle document ID');
    }
    return buildFirestoreDocumentsBaseUrl() + '/cattle/' + encodeURIComponent(cleanId);
  }

  function buildCattleCollectionQueryUrl() {
    return buildFirestoreDocumentsBaseUrl() + ':runQuery';
  }

  /**
   * Builds a Firestore REST structuredQuery targeting the 'cattle' collection
   * filtered strictly by animalCode AND publicApproved == true.
   */
  function buildCattleQueryPayload(animalCode) {
    var code = normalizeAnimalCode(animalCode);
    if (!code) throw new Error('Invalid animal code');
    return {
      structuredQuery: {
        from: [{ collectionId: 'cattle' }],
        where: {
          compositeFilter: {
            op: 'AND',
            filters: [
              {
                fieldFilter: {
                  field: { fieldPath: 'animalCode' },
                  op: 'EQUAL',
                  value: { stringValue: code }
                }
              },
              {
                fieldFilter: {
                  field: { fieldPath: 'publicApproved' },
                  op: 'EQUAL',
                  value: { booleanValue: true }
                }
              }
            ]
          }
        },
        limit: 1
      }
    };
  }

  /**
   * Converts a Firebase Storage relative object path (e.g. cattle_photos/<id>/photo.jpg)
   * or gs:// bucket URI into a safe HTTPS Firebase Storage media URL.
   */
  function buildFirebaseStorageMediaUrl(storagePath) {
    if (typeof storagePath !== 'string') return '';
    var trimmed = storagePath.trim();
    if (!trimmed) return '';

    var bucket = FIREBASE_STORAGE_BUCKET;
    var objectPath = '';
    if (/^gs:\/\//i.test(trimmed)) {
      var withoutScheme = trimmed.slice(5);
      var slashIdx = withoutScheme.indexOf('/');
      if (slashIdx <= 0 || slashIdx >= withoutScheme.length - 1) return '';
      bucket = withoutScheme.slice(0, slashIdx).trim();
      objectPath = withoutScheme.slice(slashIdx + 1).trim();
    } else if (/^cattle_photos\/|^payment_qr\//i.test(trimmed)) {
      objectPath = trimmed.replace(/^\/+/, '');
    } else {
      return '';
    }

    if (!objectPath || objectPath.indexOf('..') !== -1) return '';
    return (
      'https://firebasestorage.googleapis.com/v0/b/' +
      encodeURIComponent(bucket) +
      '/o/' +
      encodeURIComponent(objectPath) +
      '?alt=media'
    );
  }

  /**
   * Recursively decodes Firestore REST Value objects (primitives, mapValue, arrayValue).
   */
  function readFirestoreValue(fieldObj) {
    if (!fieldObj || typeof fieldObj !== 'object') return null;
    if (typeof fieldObj.stringValue === 'string') return fieldObj.stringValue;
    if (typeof fieldObj.booleanValue === 'boolean') return fieldObj.booleanValue;
    if (typeof fieldObj.integerValue !== 'undefined') return Number(fieldObj.integerValue);
    if (typeof fieldObj.doubleValue !== 'undefined') return Number(fieldObj.doubleValue);
    if (typeof fieldObj.timestampValue === 'string') return fieldObj.timestampValue;
    if (fieldObj.nullValue !== undefined) return null;
    if (fieldObj.mapValue && typeof fieldObj.mapValue === 'object') {
      var out = {};
      var mapFields = fieldObj.mapValue.fields || {};
      var keys = Object.keys(mapFields);
      for (var i = 0; i < keys.length; i++) {
        out[keys[i]] = readFirestoreValue(mapFields[keys[i]]);
      }
      return out;
    }
    if (fieldObj.arrayValue && typeof fieldObj.arrayValue === 'object') {
      var arr = fieldObj.arrayValue.values || [];
      var list = [];
      for (var j = 0; j < arr.length; j++) {
        list.push(readFirestoreValue(arr[j]));
      }
      return list;
    }
    return null;
  }

  function isSafeHttpOrDataImageUrl(url) {
    if (typeof url !== 'string') return false;
    var trimmed = url.trim();
    if (!trimmed) return false;
    if (/^https:\/\//i.test(trimmed)) return true;
    if (/^data:image\/(jpeg|jpg|png|webp);base64,[A-Za-z0-9+/=]+$/i.test(trimmed)) return true;
    return false;
  }

  function parseHealthHistory(fieldObj) {
    var raw = readFirestoreValue(fieldObj);
    if (!Array.isArray(raw)) return [];
    var items = [];
    for (var i = 0; i < raw.length && items.length < 15; i++) {
      var entry = raw[i];
      if (!entry || typeof entry !== 'object') continue;
      var title = String(entry.title || '').trim();
      var recordType = String(entry.recordType || 'VET_VISIT').trim().toUpperCase();
      var medicine = String(entry.medicine || '').trim();
      var vetName = String(entry.vetName || '').trim();
      var dateStr = String(entry.dateStr || '').trim();
      var nextFollowUpDate = String(entry.nextFollowUpDate || '').trim();
      var weightVal = Number(entry.weightKg || 0);
      if (!title && !medicine && !nextFollowUpDate) continue;
      items.push({
        recordType: recordType,
        title: title,
        medicine: medicine,
        vetName: vetName,
        weightKg: isFinite(weightVal) && weightVal > 0 ? weightVal : 0,
        nextFollowUpDate: nextFollowUpDate,
        dateStr: dateStr
      });
    }
    return items;
  }

  function parseFeedSummary(fieldObj) {
    var raw = readFirestoreValue(fieldObj);
    if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null;
    var logDate = String(raw.logDate || '').trim();
    var greenFodderKg = Number(raw.greenFodderKg || 0);
    var dryFodderBhusaKg = Number(raw.dryFodderBhusaKg || 0);
    var concentrateKg = Number(raw.concentrateKg || 0);
    var waterLiters = Number(raw.waterLiters || 0);
    var shedCleaned = raw.shedCleaned === true;
    if (!logDate && greenFodderKg <= 0 && dryFodderBhusaKg <= 0 && concentrateKg <= 0 && waterLiters <= 0) {
      return null;
    }
    return {
      logDate: logDate,
      greenFodderKg: isFinite(greenFodderKg) && greenFodderKg >= 0 ? greenFodderKg : 0,
      dryFodderBhusaKg: isFinite(dryFodderBhusaKg) && dryFodderBhusaKg >= 0 ? dryFodderBhusaKg : 0,
      concentrateKg: isFinite(concentrateKg) && concentrateKg >= 0 ? concentrateKg : 0,
      waterLiters: isFinite(waterLiters) && waterLiters >= 0 ? waterLiters : 0,
      shedCleaned: shedCleaned
    };
  }

  /**
   * Parses a Firestore REST document from either `publicCattleCards/{animalCode}` OR `cattle/{docId}`
   * into a strictly sanitized, public-safe cattle profile model.
   * Returns null if document is missing publicApproved === true or lacks required identity fields.
   * Never copies internal private fields (notes, costInr, recordedBy, createdBy, phone, doc ID).
   */
  function parsePublicCattleDocument(docJson, fallbackCattleId) {
    if (!docJson || typeof docJson !== 'object' || !docJson.fields) return null;
    var f = docJson.fields;
    var approved = readFirestoreValue(f.publicApproved);
    if (approved !== true) return null;

    var animalCode =
      normalizeAnimalCode(readFirestoreValue(f.animalCode) || '') ||
      normalizeAnimalCode(fallbackCattleId || '') ||
      (typeof fallbackCattleId === 'string' && CATTLE_ID_REGEX.test(fallbackCattleId.trim())
        ? fallbackCattleId.trim()
        : null);
    var name = String(readFirestoreValue(f.name) || '').trim();
    if (!animalCode || !name) return null;

    var rawPhotoUrl = String(readFirestoreValue(f.photoUrl) || readFirestoreValue(f.photoUri) || '').trim();
    var rawStoragePath = String(readFirestoreValue(f.photoStoragePath) || '').trim();
    var resolvedPhotoUrl = '';
    if (isSafeHttpOrDataImageUrl(rawPhotoUrl)) {
      resolvedPhotoUrl = rawPhotoUrl;
    } else if (rawStoragePath) {
      var mediaUrl = buildFirebaseStorageMediaUrl(rawStoragePath);
      if (isSafeHttpOrDataImageUrl(mediaUrl)) resolvedPhotoUrl = mediaUrl;
    }

    var rawPhotoDataUrl = String(readFirestoreValue(f.photoDataUrl) || '').trim();
    var weightVal = Number(readFirestoreValue(f.weightKg) || 0);
    var monthlySupportVal = Number(readFirestoreValue(f.monthlySupportInr) || 0);

    return {
      animalCode: animalCode,
      name: name,
      category: String(readFirestoreValue(f.category) || 'COW').trim().toUpperCase(),
      breed: String(readFirestoreValue(f.breed) || '').trim(),
      sex: String(readFirestoreValue(f.sex) || 'FEMALE').trim().toUpperCase(),
      ageText: String(readFirestoreValue(f.ageText) || '').trim(),
      birthDate: String(readFirestoreValue(f.birthDate) || '').trim(),
      colour: String(readFirestoreValue(f.colour) || '').trim(),
      weightKg: isFinite(weightVal) && weightVal > 0 ? weightVal : 0,
      entryDate: String(readFirestoreValue(f.entryDate) || '').trim(),
      shedNumber: String(readFirestoreValue(f.shedNumber) || '').trim(),
      healthStatus: String(readFirestoreValue(f.healthStatus) || 'HEALTHY').trim().toUpperCase(),
      vaccinationSummary: String(readFirestoreValue(f.vaccinationSummary) || '').trim(),
      lastHealthCheckup: String(readFirestoreValue(f.lastHealthCheckup) || '').trim(),
      identificationMarks: String(readFirestoreValue(f.identificationMarks) || '').trim(),
      sponsorshipAvailable: readFirestoreValue(f.sponsorshipAvailable) === true,
      monthlySupportInr: isFinite(monthlySupportVal) && monthlySupportVal > 0 ? Math.round(monthlySupportVal) : 0,
      healthHistory: parseHealthHistory(f.healthHistory),
      feedSummary: parseFeedSummary(f.feedSummary),
      photoUrl: resolvedPhotoUrl,
      photoDataUrl: isSafeHttpOrDataImageUrl(rawPhotoDataUrl) ? rawPhotoDataUrl : '',
      goshalaNameHi: String(readFirestoreValue(f.goshalaNameHi) || 'जय भोले गौशाला समिति').trim(),
      goshalaNameEn: String(readFirestoreValue(f.goshalaNameEn) || 'Jay Bhole Gosala Samiti').trim(),
      goshalaAddressHi: String(readFirestoreValue(f.goshalaAddressHi) || 'ग्राम – मेहदोरा, विकासखंड – पोरसा, जिला – मुरैना, मध्य प्रदेश, भारत।').trim(),
      goshalaAddressEn: String(readFirestoreValue(f.goshalaAddressEn) || 'Village – Mehdora, Block – Porsa, District – Morena, Madhya Pradesh, India.').trim(),
      qrUrl: PUBLIC_HOSTING_ORIGIN + '/cattle/' + encodeURIComponent(animalCode),
      publicApproved: true
    };
  }

  /**
   * Fetches the real cattle profile from Firestore:
   * 1. Primary: GET /publicCattleCards/{animalCode} (public-safe projection with photo, healthHistory & feedSummary).
   * 2. Secondary fallback (on 404): Queries the 'cattle' collection by animalCode + publicApproved == true,
   *    and if empty, fetches direct GET /cattle/{rawCattleId} (preserving case-sensitive Firestore doc IDs),
   *    stripping all private fields via parsePublicCattleDocument.
   * Returns { status: 'ok', card } | { status: 'not_found_cattle' | 'private' | 'general', card: null }.
   */
  async function fetchCattleRecordFromFirestore(cattleId, fetchImpl, options) {
    var fetcher = fetchImpl || (typeof fetch === 'function' ? fetch : null);
    if (!fetcher) return { status: 'general', card: null };

    var rawCattleId = String(cattleId || '').trim();
    if (!CATTLE_ID_REGEX.test(rawCattleId)) {
      return { status: 'invalid', card: null };
    }
    var normalizedCode = normalizeAnimalCode(rawCattleId);
    var opts = options || {};
    var appCheckToken =
      typeof opts.appCheckToken === 'string'
        ? opts.appCheckToken
        : await getWebAppCheckToken(false);

    // 1. Primary lookup in publicCattleCards/{animalCode} when valid Animal Code
    if (normalizedCode) {
      var publicUrl = buildFirestoreDocumentUrl(normalizedCode);
      var publicRes = await fetcher(publicUrl, {
        method: 'GET',
        headers: buildFirestoreRequestHeaders(null, appCheckToken),
        cache: 'no-store'
      });

      if (publicRes.status === 401) {
        var refreshedToken =
          typeof opts.refreshAppCheckToken === 'function'
            ? await opts.refreshAppCheckToken()
            : await getWebAppCheckToken(true);
        if (isValidJwtLikeToken(refreshedToken)) {
          appCheckToken = refreshedToken;
          publicRes = await fetcher(publicUrl, {
            method: 'GET',
            headers: buildFirestoreRequestHeaders(null, appCheckToken),
            cache: 'no-store'
          });
        }
      }

      if (publicRes.ok) {
        var publicDoc = await publicRes.json();
        var parsedPublic = parsePublicCattleDocument(publicDoc, normalizedCode);
        if (parsedPublic) return { status: 'ok', card: parsedPublic };
        return { status: 'private', card: null };
      }

      if (publicRes.status === 401) {
        return { status: 'app_check_required', card: null };
      }

      if (publicRes.status === 403) {
        return { status: 'private', card: null };
      }

      if (publicRes.status !== 404) {
        return { status: 'general', card: null };
      }

      // 2. Fallback lookup in 'cattle' collection (query by animalCode + publicApproved == true)
      try {
        var queryRes = await fetcher(buildCattleCollectionQueryUrl(), {
          method: 'POST',
          headers: buildFirestoreRequestHeaders({ 'Content-Type': 'application/json' }, appCheckToken),
          body: JSON.stringify(buildCattleQueryPayload(normalizedCode)),
          cache: 'no-store'
        });

        if (queryRes.ok) {
          var rows = await queryRes.json();
          if (Array.isArray(rows)) {
            for (var i = 0; i < rows.length; i++) {
              if (rows[i] && rows[i].document) {
                var parsedFromQuery = parsePublicCattleDocument(rows[i].document, normalizedCode);
                if (parsedFromQuery) return { status: 'ok', card: parsedFromQuery };
              }
            }
          }
        }
      } catch (_) {
        // Ignore fallback network/rule rejection and proceed to direct doc check
      }
    }

    // 3. Direct document lookup in 'cattle/{cattleId}' (preserves case-sensitive Firestore doc IDs)
    try {
      var directRes = await fetcher(buildCattleDocumentUrl(rawCattleId), {
        method: 'GET',
        headers: buildFirestoreRequestHeaders(null, appCheckToken),
        cache: 'no-store'
      });
      if (directRes.ok) {
        var directDoc = await directRes.json();
        var parsedDirect = parsePublicCattleDocument(directDoc, rawCattleId);
        if (parsedDirect) return { status: 'ok', card: parsedDirect };
        return { status: 'private', card: null };
      }
    } catch (_) {
      // Fall through to clean not_found_cattle result
    }

    return { status: 'not_found_cattle', card: null };
  }

  function buildWhatsAppShareUrl(card, lang) {
    var isEn = lang === 'en';
    var lines = isEn
      ? [
          card.goshalaNameEn + ' — Digital Cattle Profile',
          'Name: ' + card.name + ' (' + card.animalCode + ')',
          'Breed: ' + (card.breed || 'Not recorded') + ' | Health: ' + (I18N.en.healthMap[card.healthStatus] || card.healthStatus),
          'View Full Profile: ' + card.qrUrl
        ]
      : [
          card.goshalaNameHi + ' — संपूर्ण डिजिटल गौ प्रोफ़ाइल',
          'नाम: ' + card.name + ' (' + card.animalCode + ')',
          'नस्ल: ' + (card.breed || 'उपलब्ध नहीं') + ' | स्वास्थ्य: ' + (I18N.hi.healthMap[card.healthStatus] || card.healthStatus),
          'पूरी प्रोफ़ाइल देखें: ' + card.qrUrl
        ];
    return 'https://wa.me/?text=' + encodeURIComponent(lines.join('\n'));
  }

  var DONATION_PRESET_AMOUNTS = [51, 101, 251, 501, 1100, 2100];
  var DONATION_UI_PRESET_AMOUNTS = [51, 101, 251, 501, 1001, 1100, 2100];
  var DEFAULT_FUNCTIONS_BASE_URL = 'https://us-central1-' + FIREBASE_PROJECT_ID + '.cloudfunctions.net';

  function buildWebUpiUri(upiVpa, payeeName, amountInr, purpose, transactionRef) {
    var vpa = String(upiVpa || '').trim();
    var amt = Number(amountInr || 0);
    if (!vpa || vpa.indexOf('@') === -1 || !isFinite(amt) || amt < 1) return '';
    var pn = String(payeeName || 'Jay Bhole Gosala Samiti').trim();
    var note = 'Jay Bhole Gosala ' + String(purpose || 'GAU_SEVA').trim();
    var uri =
      'upi://pay?pa=' + encodeURIComponent(vpa) +
      '&pn=' + encodeURIComponent(pn) +
      '&am=' + encodeURIComponent(String(Math.round(amt * 100) / 100)) +
      '&cu=INR' +
      '&tn=' + encodeURIComponent(note.slice(0, 60));
    var tr = String(transactionRef || '').trim();
    if (tr) {
      uri += '&tr=' + encodeURIComponent(tr.slice(0, 35));
    }
    return uri;
  }

  function validateWebDonationForm(input, lang, options) {
    var isEn = lang === 'en';
    var data = input || {};
    var opts = options || {};
    var requireDonorName = opts.requireDonorName !== false;
    var amt = Number(data.amountInr || 0);
    if (!isFinite(amt) || amt < 1 || amt > 10000000) {
      return isEn
        ? 'Please enter a valid donation amount between ₹1 and ₹1,00,00,000.'
        : 'कृपया ₹1 से ₹1,00,00,000 के बीच मान्य दान राशि दर्ज करें।';
    }
    var anonymous = Boolean(data.anonymous);
    var name = String(data.donorName || '').trim();
    if (!anonymous && requireDonorName && name.length < 2) {
      return isEn
        ? 'Please enter donor name or select Anonymous Donation.'
        : 'कृपया दानदाता का नाम दर्ज करें या गुप्त दान चुनें।';
    }
    if (!anonymous && !requireDonorName && name.length > 0 && name.length < 2) {
      return isEn
        ? 'Enter at least 2 characters for donor name or leave blank.'
        : 'कृपया कम से कम 2 अक्षरों का नाम दर्ज करें या रिक्त छोड़ें।';
    }
    var phoneDigits = String(data.donorPhone || '').replace(/\D/g, '');
    if (String(data.donorPhone || '').trim() && (phoneDigits.length < 10 || phoneDigits.length > 15)) {
      return isEn ? 'Please enter a valid 10-digit mobile number.' : 'कृपया मान्य 10 अंकों का मोबाइल नंबर दर्ज करें।';
    }
    var email = String(data.donorEmail || '').trim();
    if (email && (email.indexOf('@') === -1 || email.indexOf('.') === -1)) {
      return isEn ? 'Please enter a valid email address.' : 'कृपया मान्य ईमेल पता दर्ज करें।';
    }
    if (data.paymentMode === 'UPI') {
      var ref = String(data.paymentProviderRef || '').trim();
      var isPlaceholder = /^(MANUAL_PENDING|UPI_PENDING_UTR|CASH_PENDING|PENDING)$/i.test(ref);
      if (!ref || ref.length < 5 || isPlaceholder) {
        return isEn
          ? 'Please enter a valid UPI UTR / Transaction Reference after paying.'
          : 'भुगतान के बाद कृपया मान्य UPI UTR / ट्रांजेक्शन संदर्भ संख्या दर्ज करें।';
      }
    }
    return null;
  }

  function isWebDonationReceiptUnlocked(donation) {
    return Boolean(donation && donation.paymentStatus === 'VERIFIED_SUCCESS');
  }

  function formatWebDonationDonorName(donation, lang) {
    if (!donation) return '';
    var isEn = lang === 'en';
    if (donation.anonymous === true) {
      return isEn ? 'Anonymous Donor' : 'गुप्त दाता';
    }
    return String(donation.donorName || '').trim() || (isEn ? 'Donor' : 'गौसेवक');
  }

  function buildDonationReceiptWhatsAppUrl(donation, lang) {
    if (!isWebDonationReceiptUnlocked(donation)) return null;
    var isEn = lang === 'en';
    var donor = formatWebDonationDonorName(donation, lang);
    var ref = String(donation.paymentId || donation.paymentProviderRef || '-').trim();
    var lines = isEn
      ? [
          'Jay Bhole Gosala Samiti — Verified Donation Receipt',
          'Receipt No.: ' + (donation.receiptNumber || '-'),
          'Donor: ' + donor,
          'Amount: ₹' + Math.round(Number(donation.amountInr || 0)),
          'Purpose: ' + (donation.purpose || 'GAU_SEVA'),
          'Date: ' + (donation.dateStr || ''),
          'Payment Ref: ' + ref,
          'Status: VERIFIED_SUCCESS',
          'Donate Online: ' + PUBLIC_HOSTING_ORIGIN + '/donate'
        ]
      : [
          'जय भोले गौशाला समिति — सत्यापित दान रसीद',
          'रसीद संख्या: ' + (donation.receiptNumber || '-'),
          'दानदाता: ' + donor,
          'राशि: ₹' + Math.round(Number(donation.amountInr || 0)),
          'उद्देश्य: ' + (donation.purpose || 'GAU_SEVA'),
          'तिथि: ' + (donation.dateStr || ''),
          'भुगतान संदर्भ: ' + ref,
          'स्थिति: सत्यापित सफल (VERIFIED_SUCCESS)',
          'ऑनलाइन दान: ' + PUBLIC_HOSTING_ORIGIN + '/donate'
        ];
    return 'https://wa.me/?text=' + encodeURIComponent(lines.join('\n'));
  }

  var DEFAULT_INITIAL_UPI_VPA = '7016349563@kotakbank';
  var DEFAULT_INITIAL_PAYEE_NAME = 'Lovkush Singh Baghel';
  var DEFAULT_INITIAL_BANK_NAME = 'Kotak Mahindra Bank (Kotak 811)';
  var DEFAULT_INITIAL_QR_ASSET = '/assets/kotak-811-initial-qr.png';

  function defaultInitialWebPaymentConfig() {
    return {
      paymentsEnabled: true,
      upiVpa: DEFAULT_INITIAL_UPI_VPA,
      upiPayeeName: DEFAULT_INITIAL_PAYEE_NAME,
      upiQrImageUrl: '',
      upiQrStoragePath: '',
      bankAccountHolderName: DEFAULT_INITIAL_PAYEE_NAME,
      bankName: DEFAULT_INITIAL_BANK_NAME,
      bankAccountNumber: '',
      bankIfscCode: '',
      bankBranch: '',
      razorpayEnabled: false,
      razorpayKeyId: '',
      functionsBaseUrl: DEFAULT_FUNCTIONS_BASE_URL
    };
  }

  function isInitialKotakWebDefault(cfg) {
    if (!cfg || cfg.paymentsEnabled === false) return false;
    var hasUploadedQr = Boolean(cfg.upiQrImageUrl && /^https:\/\//i.test(cfg.upiQrImageUrl));
    return !hasUploadedQr && String(cfg.upiVpa || '').trim().toLowerCase() === DEFAULT_INITIAL_UPI_VPA;
  }

  function parsePublicPaymentConfigDoc(docJson) {
    if (!docJson || !docJson.fields) {
      return defaultInitialWebPaymentConfig();
    }
    var f = docJson.fields;
    var rawEnabled = readFirestoreValue(f.paymentsEnabled);
    var paymentsEnabled = rawEnabled === undefined || rawEnabled === null ? true : rawEnabled === true;
    var upiVpa = String(readFirestoreValue(f.upiVpa) || '').trim();
    var upiPayeeName = String(readFirestoreValue(f.upiPayeeName) || DEFAULT_INITIAL_PAYEE_NAME).trim();
    var rawQrUrl = String(readFirestoreValue(f.upiQrImageUrl) || '').trim();
    var rawQrStoragePath = String(readFirestoreValue(f.upiQrStoragePath) || '').trim();
    var updatedBy = String(readFirestoreValue(f.updatedBy) || '').trim();
    if (paymentsEnabled && !upiVpa && !rawQrUrl && !rawQrStoragePath && !updatedBy) {
      return defaultInitialWebPaymentConfig();
    }
    var upiQrImageUrl = /^https:\/\//i.test(rawQrUrl)
      ? rawQrUrl
      : (/^payment_qr\//i.test(rawQrStoragePath) ? buildFirebaseStorageMediaUrl(rawQrStoragePath) : '');
    var bankAccountHolderName = String(readFirestoreValue(f.bankAccountHolderName) || '').trim();
    var bankName = String(readFirestoreValue(f.bankName) || '').trim();
    var bankAccountNumber = String(readFirestoreValue(f.bankAccountNumber) || '').trim();
    var bankIfscCode = String(readFirestoreValue(f.bankIfscCode) || '').trim().toUpperCase();
    var bankBranch = String(readFirestoreValue(f.bankBranch) || '').trim();
    var razorpayEnabled = readFirestoreValue(f.razorpayEnabled) === true;
    var razorpayKeyId = String(readFirestoreValue(f.razorpayKeyId) || '').trim();
    var rawUrl = String(readFirestoreValue(f.functionsBaseUrl) || '').trim().replace(/\/+$/, '');
    return {
      paymentsEnabled: paymentsEnabled,
      upiVpa: upiVpa,
      upiPayeeName: upiPayeeName,
      upiQrImageUrl: upiQrImageUrl,
      upiQrStoragePath: rawQrStoragePath,
      bankAccountHolderName: bankAccountHolderName,
      bankName: bankName,
      bankAccountNumber: bankAccountNumber,
      bankIfscCode: bankIfscCode,
      bankBranch: bankBranch,
      razorpayEnabled: razorpayEnabled,
      razorpayKeyId: razorpayKeyId,
      functionsBaseUrl: /^https:\/\//i.test(rawUrl) ? rawUrl : DEFAULT_FUNCTIONS_BASE_URL
    };
  }

  function hasWebOfficialUpiOrQr(cfg) {
    if (!cfg) return false;
    var hasVpa = Boolean(cfg.upiVpa && cfg.upiVpa.indexOf('@') !== -1);
    var hasQr = Boolean(cfg.upiQrImageUrl && /^https:\/\//i.test(cfg.upiQrImageUrl));
    return hasVpa || hasQr;
  }

  function hasWebAnyBankInfo(cfg) {
    if (!cfg) return false;
    return Boolean(
      cfg.bankAccountHolderName ||
        cfg.bankName ||
        cfg.bankAccountNumber ||
        cfg.bankIfscCode ||
        cfg.bankBranch
    );
  }

  function isWebRazorpayConfigured(cfg) {
    return Boolean(
      cfg &&
        cfg.paymentsEnabled !== false &&
        cfg.razorpayEnabled === true &&
        /^rzp_(live|test)_[A-Za-z0-9]+$/i.test(String(cfg.razorpayKeyId || '').trim())
    );
  }

  async function fetchPublicPaymentConfigFromFirestore(fetchImpl, options) {
    var fetcher = fetchImpl || (typeof fetch === 'function' ? fetch : null);
    if (!fetcher) return parsePublicPaymentConfigDoc(null);
    var opts = options || {};
    var token = typeof opts.appCheckToken === 'string' ? opts.appCheckToken : await getWebAppCheckToken(false);
    var url = buildFirestoreDocumentsBaseUrl() + '/payment_config/public';
    try {
      var res = await fetcher(url, {
        method: 'GET',
        headers: buildFirestoreRequestHeaders(null, token),
        cache: 'no-store'
      });
      if (!res.ok) return parsePublicPaymentConfigDoc(null);
      var docJson = await res.json();
      return parsePublicPaymentConfigDoc(docJson);
    } catch (_) {
      return parsePublicPaymentConfigDoc(null);
    }
  }

  async function submitWebDonationToServer(mode, payload, functionsBaseUrl, fetchImpl, options) {
    var fetcher = fetchImpl || (typeof fetch === 'function' ? fetch : null);
    if (!fetcher) return { ok: false, status: 0, code: 'FETCH_UNAVAILABLE', message: 'Network unavailable' };
    var cleanBase = String(functionsBaseUrl || DEFAULT_FUNCTIONS_BASE_URL).trim().replace(/\/+$/, '');
    var endpoint = mode === 'RAZORPAY' ? cleanBase + '/createDonationOrder' : cleanBase + '/submitUpiOrManualDonation';
    var opts = options || {};
    var lang = opts.lang === 'en' ? 'en' : 'hi';
    var getAcToken = typeof opts.refreshAppCheckToken === 'function'
      ? function (force) {
          return force ? opts.refreshAppCheckToken() : (typeof opts.appCheckToken === 'string' ? Promise.resolve(opts.appCheckToken) : getWebAppCheckToken(false));
        }
      : function (force) {
          return !force && typeof opts.appCheckToken === 'string' ? Promise.resolve(opts.appCheckToken) : getWebAppCheckToken(force);
        };
    var getAuthToken = typeof opts.getIdToken === 'function'
      ? opts.getIdToken
      : function (force) {
          return !force && typeof opts.idToken === 'string' ? Promise.resolve(opts.idToken) : getWebAuthIdToken(force);
        };

    try {
      for (var attempt = 0; attempt < 2; attempt++) {
        var acToken = await getAcToken(attempt > 0);
        var idToken = await getAuthToken(attempt > 0);
        var headers = buildFirestoreRequestHeaders({ 'Content-Type': 'application/json' }, acToken);
        if (idToken) headers.Authorization = 'Bearer ' + idToken;

        var res = await fetcher(endpoint, {
          method: 'POST',
          headers: headers,
          body: JSON.stringify(payload || {}),
          cache: 'no-store'
        });
        var data = {};
        try {
          data = await res.json();
        } catch (_) {
          data = {};
        }

        if (res.status === 401 && attempt === 0) {
          continue;
        }

        var localizedMsg = lang === 'en'
          ? String(data.messageEn || data.message || data.messageHi || '')
          : String(data.messageHi || data.message || data.messageEn || '');

        return {
          ok: Boolean(res.ok && data.ok !== false),
          status: res.status,
          code: String(data.code || data.error || ''),
          message: localizedMsg,
          data: data
        };
      }
      return { ok: false, status: 401, code: 'AUTH_REQUIRED', message: 'Authentication required' };
    } catch (err) {
      return {
        ok: false,
        status: 0,
        code: 'NETWORK_ERROR',
        message: err && err.message ? String(err.message) : 'Network failure'
      };
    }
  }

  async function verifyWebRazorpayPayment(payload, functionsBaseUrl, fetchImpl, options) {
    var fetcher = fetchImpl || (typeof fetch === 'function' ? fetch : null);
    if (!fetcher) return { ok: false, status: 0, code: 'FETCH_UNAVAILABLE', message: 'Network unavailable' };
    var cleanBase = String(functionsBaseUrl || DEFAULT_FUNCTIONS_BASE_URL).trim().replace(/\/+$/, '');
    var endpoint = cleanBase + '/verifyDonationPayment';
    var opts = options || {};
    var lang = opts.lang === 'en' ? 'en' : 'hi';
    var getAcToken = typeof opts.refreshAppCheckToken === 'function'
      ? function (force) {
          return force ? opts.refreshAppCheckToken() : (typeof opts.appCheckToken === 'string' ? Promise.resolve(opts.appCheckToken) : getWebAppCheckToken(false));
        }
      : function (force) {
          return !force && typeof opts.appCheckToken === 'string' ? Promise.resolve(opts.appCheckToken) : getWebAppCheckToken(force);
        };
    var getAuthToken = typeof opts.getIdToken === 'function'
      ? opts.getIdToken
      : function (force) {
          return !force && typeof opts.idToken === 'string' ? Promise.resolve(opts.idToken) : getWebAuthIdToken(force);
        };

    try {
      for (var attempt = 0; attempt < 2; attempt++) {
        var acToken = await getAcToken(attempt > 0);
        var idToken = await getAuthToken(attempt > 0);
        var headers = buildFirestoreRequestHeaders({ 'Content-Type': 'application/json' }, acToken);
        if (idToken) headers.Authorization = 'Bearer ' + idToken;

        var res = await fetcher(endpoint, {
          method: 'POST',
          headers: headers,
          body: JSON.stringify(payload || {}),
          cache: 'no-store'
        });
        var data = {};
        try {
          data = await res.json();
        } catch (_) {
          data = {};
        }

        if (res.status === 401 && attempt === 0) {
          continue;
        }

        var localizedMsg = lang === 'en'
          ? String(data.messageEn || data.message || data.messageHi || '')
          : String(data.messageHi || data.message || data.messageEn || '');

        var verified = Boolean(res.ok && (data.verified === true || (data.ok !== false && data.paymentStatus === 'VERIFIED_SUCCESS')));
        return {
          ok: verified,
          status: res.status,
          code: String(data.code || data.error || ''),
          message: localizedMsg,
          data: data
        };
      }
      return { ok: false, status: 401, code: 'AUTH_REQUIRED', message: 'Authentication required' };
    } catch (err) {
      return {
        ok: false,
        status: 0,
        code: 'NETWORK_ERROR',
        message: err && err.message ? String(err.message) : 'Network failure'
      };
    }
  }

  async function checkWebDonationStatus(donationId, functionsBaseUrl, fetchImpl, options) {
    var fetcher = fetchImpl || (typeof fetch === 'function' ? fetch : null);
    if (!fetcher) return { ok: false, status: 0, code: 'FETCH_UNAVAILABLE', message: 'Network unavailable' };
    var cleanBase = String(functionsBaseUrl || DEFAULT_FUNCTIONS_BASE_URL).trim().replace(/\/+$/, '');
    var endpoint = cleanBase + '/checkDonationPaymentStatus';
    var opts = options || {};
    var lang = opts.lang === 'en' ? 'en' : 'hi';
    var getAcToken = typeof opts.refreshAppCheckToken === 'function'
      ? function (force) {
          return force ? opts.refreshAppCheckToken() : (typeof opts.appCheckToken === 'string' ? Promise.resolve(opts.appCheckToken) : getWebAppCheckToken(false));
        }
      : function (force) {
          return !force && typeof opts.appCheckToken === 'string' ? Promise.resolve(opts.appCheckToken) : getWebAppCheckToken(force);
        };
    var getAuthToken = typeof opts.getIdToken === 'function'
      ? opts.getIdToken
      : function (force) {
          return !force && typeof opts.idToken === 'string' ? Promise.resolve(opts.idToken) : getWebAuthIdToken(force);
        };

    try {
      for (var attempt = 0; attempt < 2; attempt++) {
        var acToken = await getAcToken(attempt > 0);
        var idToken = await getAuthToken(attempt > 0);
        var headers = buildFirestoreRequestHeaders({ 'Content-Type': 'application/json' }, acToken);
        if (idToken) headers.Authorization = 'Bearer ' + idToken;

        var res = await fetcher(endpoint, {
          method: 'POST',
          headers: headers,
          body: JSON.stringify({ donationId: String(donationId || '').trim() }),
          cache: 'no-store'
        });
        var data = {};
        try {
          data = await res.json();
        } catch (_) {
          data = {};
        }

        if (res.status === 401 && attempt === 0) {
          continue;
        }

        var localizedMsg = lang === 'en'
          ? String(data.messageEn || data.message || data.messageHi || '')
          : String(data.messageHi || data.message || data.messageEn || '');

        var verified = Boolean(res.ok && (data.verified === true || data.paymentStatus === 'VERIFIED_SUCCESS'));
        return {
          ok: verified,
          status: res.status,
          code: String(data.code || data.error || ''),
          message: localizedMsg,
          data: data
        };
      }
      return { ok: false, status: 401, code: 'AUTH_REQUIRED', message: 'Authentication required' };
    } catch (err) {
      return {
        ok: false,
        status: 0,
        code: 'NETWORK_ERROR',
        message: err && err.message ? String(err.message) : 'Network failure'
      };
    }
  }

  function buildRazorpayCheckoutOptions(params) {
    var p = params || {};
    var orderData = p.orderData || {};
    var donor = p.donor || {};
    return {
      key: String(orderData.razorpayKeyId || p.razorpayKeyId || '').trim(),
      amount: Number(orderData.amountPaise || 0),
      currency: 'INR',
      name: 'Jay Bhole Gosala Samiti',
      description: 'Gau Seva Donation (' + String(p.purpose || 'GAU_SEVA') + ')',
      order_id: String(orderData.orderId || '').trim(),
      prefill: {
        name: String(donor.donorName || '').trim(),
        email: String(donor.donorEmail || '').trim(),
        contact: String(donor.donorPhone || '').trim()
      },
      theme: { color: '#124B32' },
      handler: typeof p.onSuccess === 'function' ? p.onSuccess : function () {},
      modal: {
        ondismiss: typeof p.onDismiss === 'function' ? p.onDismiss : function () {}
      }
    };
  }

  function classifyDeleteAccountOutcome(status, data, lang) {
    var d = data || {};
    var code = String(d.code || d.error || '').trim().toUpperCase();
    var jobStatus = String(d.status || '').trim().toUpperCase();
    var jobId = String(d.jobId || '').trim();
    var isEn = lang === 'en';
    var msgHi = String(d.messageHi || d.message || '').trim();
    var msgEn = String(d.messageEn || d.message || '').trim();

    if (status >= 200 && status < 300 && (d.ok === true || jobStatus === 'COMPLETED') && jobStatus !== 'FAILED_RETRYABLE') {
      return {
        ok: true,
        status: status,
        code: code || 'COMPLETED',
        outcomeKind: 'completed',
        shouldSignOut: true,
        jobId: jobId,
        nextRetryAtMs: null,
        messageHi: msgHi || 'आपका खाता सफलतापूर्वक हटा दिया गया है।',
        messageEn: msgEn || 'Your account has been permanently deleted.',
        message: isEn ? (msgEn || 'Your account has been permanently deleted.') : (msgHi || 'आपका खाता सफलतापूर्वक हटा दिया गया है।')
      };
    }

    if (status === 202 || jobStatus === 'FAILED_RETRYABLE') {
      return {
        ok: false,
        status: status || 202,
        code: code || 'FAILED_RETRYABLE',
        outcomeKind: 'pending_retryable',
        shouldSignOut: true,
        jobId: jobId,
        nextRetryAtMs: d.nextRetryAtMs ? Number(d.nextRetryAtMs) : null,
        messageHi: msgHi || 'आपका खाता लॉक कर दिया गया है। शेष क्लाउड सफाई सर्वर द्वारा लगभग ~15 मिनट में स्वतः पूरी की जाएगी — कृपया दोबारा लॉगिन न करें।',
        messageEn: msgEn || 'Your account is locked. Remaining cleanup will finish automatically on the server (~15 min retry) — please do not sign back in.',
        message: isEn
          ? (msgEn || 'Your account is locked. Remaining cleanup will finish automatically on the server (~15 min retry).')
          : (msgHi || 'आपका खाता लॉक कर दिया गया है। शेष क्लाउड सफाई लगभग ~15 मिनट में स्वतः पूरी होगी।')
      };
    }

    if (code === 'ADMIN_DELETION_DEFERRED') {
      return {
        ok: false,
        status: status || 403,
        code: code,
        outcomeKind: 'admin_deferred',
        shouldSignOut: false,
        jobId: '',
        nextRetryAtMs: null,
        messageHi: msgHi || 'प्रशासक (ADMIN) खाता हटाना व स्वामित्व हस्तांतरण चरण 1 में उपलब्ध नहीं है।',
        messageEn: msgEn || 'Admin account deletion and ownership transfer are not available in Phase 1.',
        message: isEn ? (msgEn || 'Admin account deletion is not available in Phase 1.') : (msgHi || 'प्रशासक खाता विलोपन चरण 1 में उपलब्ध नहीं है।')
      };
    }

    if (code === 'REAUTH_REQUIRED' || code === 'REAUTH_PROVIDER_UNSUPPORTED') {
      return {
        ok: false,
        status: status || 403,
        code: code,
        outcomeKind: 'reauth_required',
        shouldSignOut: false,
        jobId: '',
        nextRetryAtMs: null,
        messageHi: msgHi || 'सुरक्षा के लिए कृपया Google या अपने वर्तमान पासवर्ड से अभी अपनी पहचान पुनः सत्यापित करें।',
        messageEn: msgEn || 'For security, please freshly re-authenticate with Google or your current password.',
        message: isEn ? (msgEn || 'Fresh re-authentication is required.') : (msgHi || 'कृपया अपनी पहचान अभी पुनः सत्यापित करें।')
      };
    }

    if (code === 'DELETION_IN_PROGRESS') {
      return {
        ok: false,
        status: status || 409,
        code: code,
        outcomeKind: 'in_progress',
        shouldSignOut: false,
        jobId: jobId,
        nextRetryAtMs: null,
        messageHi: msgHi || 'इस खाते के विलोपन की प्रक्रिया पहले से चल रही है। कृपया कुछ क्षण प्रतीक्षा करें।',
        messageEn: msgEn || 'Account deletion is already in progress for this account.',
        message: isEn ? (msgEn || 'Account deletion is already in progress.') : (msgHi || 'खाता विलोपन प्रक्रिया पहले से चल रही है।')
      };
    }

    if (code === 'DELETION_ESCALATED' || jobStatus === 'EXPIRED_ADMIN_ALERT') {
      return {
        ok: false,
        status: status || 409,
        code: code || 'DELETION_ESCALATED',
        outcomeKind: 'escalated',
        shouldSignOut: true,
        jobId: jobId,
        nextRetryAtMs: null,
        messageHi: msgHi || 'आपका खाता बंद कर दिया गया है और शेष सफाई समिति प्रशासक समीक्षा हेतु भेज दी गई है।',
        messageEn: msgEn || 'Your account is disabled and remaining cleanup has been escalated to an administrator.',
        message: isEn ? (msgEn || 'Account disabled and escalated to an administrator.') : (msgHi || 'खाता बंद कर दिया गया है और प्रशासक समीक्षा हेतु भेजा गया है।')
      };
    }

    if (status === 401) {
      return {
        ok: false,
        status: 401,
        code: code || 'UNAUTHORIZED',
        outcomeKind: 'unauthorized',
        shouldSignOut: false,
        jobId: '',
        nextRetryAtMs: null,
        messageHi: msgHi || 'सत्र या सुरक्षा टोकन (Auth / App Check) सत्यापित नहीं हुआ। कृपया पुनः सत्यापन करें या पेज रीलोड करें।',
        messageEn: msgEn || 'Auth or App Check verification failed. Please re-authenticate or reload and try again.',
        message: isEn ? (msgEn || 'Auth or App Check verification failed.') : (msgHi || 'सत्र या सुरक्षा टोकन सत्यापित नहीं हुआ।')
      };
    }

    return {
      ok: false,
      status: status || 500,
      code: code || 'SERVER_ERROR',
      outcomeKind: 'server_error',
      shouldSignOut: false,
      jobId: jobId,
      nextRetryAtMs: null,
      messageHi: msgHi || ('सर्वर त्रुटि (' + (status || 500) + ')। कृपया कुछ समय बाद पुनः प्रयास करें।'),
      messageEn: msgEn || ('Server error (' + (status || 500) + '). Please try again.'),
      message: isEn ? (msgEn || ('Server error (' + (status || 500) + ').')) : (msgHi || ('सर्वर त्रुटि (' + (status || 500) + ')।'))
    };
  }

  async function callDeleteUserAccountEndpoint(functionsBaseUrl, fetchImpl, options) {
    var fetcher = fetchImpl || (typeof fetch === 'function' ? fetch : null);
    var opts = options || {};
    var lang = opts.lang === 'en' ? 'en' : 'hi';
    if (!fetcher) {
      return {
        ok: false,
        status: 0,
        code: 'FETCH_UNAVAILABLE',
        outcomeKind: 'network_error',
        shouldSignOut: false,
        jobId: '',
        messageHi: 'नेटवर्क सेवा उपलब्ध नहीं है।',
        messageEn: 'Network fetch service unavailable.',
        message: lang === 'en' ? 'Network fetch service unavailable.' : 'नेटवर्क सेवा उपलब्ध नहीं है।'
      };
    }

    var cleanBase = String(functionsBaseUrl || DEFAULT_FUNCTIONS_BASE_URL).trim().replace(/\/+$/, '');
    var endpoint = cleanBase + '/deleteUserAccount';
    var getAcToken = typeof opts.getAppCheckToken === 'function'
      ? opts.getAppCheckToken
      : function (force) {
          return !force && typeof opts.appCheckToken === 'string'
            ? Promise.resolve(opts.appCheckToken)
            : getWebAppCheckToken(force);
        };
    var getAuthToken = typeof opts.getIdToken === 'function'
      ? opts.getIdToken
      : function (force) {
          return !force && typeof opts.idToken === 'string'
            ? Promise.resolve(opts.idToken)
            : getWebAuthIdToken(force);
        };

    try {
      for (var attempt = 0; attempt < 2; attempt++) {
        var idToken = await getAuthToken(true);
        if (!idToken) {
          return {
            ok: false,
            status: 401,
            code: 'UNAUTHENTICATED',
            outcomeKind: 'unauthorized',
            shouldSignOut: false,
            jobId: '',
            messageHi: 'सत्र टोकन उपलब्ध नहीं है। कृपया पहले साइन-इन और पुनः सत्यापन करें।',
            messageEn: 'Session ID token missing. Please sign in and re-authenticate first.',
            message: lang === 'en' ? 'Session ID token missing.' : 'सत्र टोकन उपलब्ध नहीं है।'
          };
        }

        var acToken = await getAcToken(attempt > 0);
        if (!isValidJwtLikeToken(acToken)) {
          return {
            ok: false,
            status: 401,
            code: 'APP_CHECK_INVALID_OR_MISSING',
            outcomeKind: 'unauthorized',
            shouldSignOut: false,
            jobId: '',
            messageHi: 'Firebase App Check सत्यापन अभी उपलब्ध नहीं है। कृपया पेज रीलोड करके पुनः प्रयास करें।',
            messageEn: 'Firebase App Check token unavailable. Please reload the page and try again.',
            message: lang === 'en' ? 'Firebase App Check token unavailable.' : 'Firebase App Check सत्यापन उपलब्ध नहीं है।'
          };
        }

        var headers = buildFirestoreRequestHeaders({
          'Content-Type': 'application/json',
          'Authorization': 'Bearer ' + idToken
        }, acToken);

        var res = await fetcher(endpoint, {
          method: 'POST',
          headers: headers,
          body: '{}',
          cache: 'no-store'
        });

        var data = {};
        try {
          data = await res.json();
        } catch (_) {
          data = {};
        }

        var code = String(data.code || data.error || '').trim().toUpperCase();
        if (res.status === 401 && attempt === 0 && (code === 'APP_CHECK_INVALID_OR_MISSING' || !code)) {
          continue;
        }

        return classifyDeleteAccountOutcome(res.status, data, lang);
      }

      return classifyDeleteAccountOutcome(401, { code: 'APP_CHECK_INVALID_OR_MISSING' }, lang);
    } catch (err) {
      var errMsg = err && err.message ? String(err.message) : 'Network connection failed';
      return {
        ok: false,
        status: 0,
        code: 'NETWORK_ERROR',
        outcomeKind: 'network_error',
        shouldSignOut: false,
        jobId: '',
        messageHi: 'इंटरनेट कनेक्शन नहीं मिल रहा है। कृपया नेटवर्क जाँचकर पुनः प्रयास करें।',
        messageEn: 'Network connection error (' + errMsg + '). Please check your internet and retry.',
        message: lang === 'en' ? ('Network error: ' + errMsg) : 'इंटरनेट कनेक्शन नहीं मिल रहा है। कृपया पुनः प्रयास करें।'
      };
    }
  }

  // Export helpers for Node unit tests
  var helpers = {
    FIREBASE_PROJECT_ID: FIREBASE_PROJECT_ID,
    FIRESTORE_DATABASE_ID: FIRESTORE_DATABASE_ID,
    FIREBASE_STORAGE_BUCKET: FIREBASE_STORAGE_BUCKET,
    PUBLIC_HOSTING_ORIGIN: PUBLIC_HOSTING_ORIGIN,
    PRIVACY_POLICY_PATH: PRIVACY_POLICY_PATH,
    TERMS_OF_SERVICE_PATH: TERMS_OF_SERVICE_PATH,
    DELETE_ACCOUNT_PATH: DELETE_ACCOUNT_PATH,
    DEFAULT_FUNCTIONS_BASE_URL: DEFAULT_FUNCTIONS_BASE_URL,
    WEB_APP_CHECK_CONFIG: WEB_APP_CHECK_CONFIG,
    DONATION_PRESET_AMOUNTS: DONATION_PRESET_AMOUNTS,
    DONATION_UI_PRESET_AMOUNTS: DONATION_UI_PRESET_AMOUNTS,
    isLocalhostHostname: isLocalhostHostname,
    isValidJwtLikeToken: isValidJwtLikeToken,
    resolveWebRecaptchaSiteKey: resolveWebRecaptchaSiteKey,
    initWebAppCheck: initWebAppCheck,
    webAppCheckState: webAppCheckState,
    initWebAuth: initWebAuth,
    webAuthState: webAuthState,
    resolveWebAuthProviderKind: resolveWebAuthProviderKind,
    checkWebUserIsAdmin: checkWebUserIsAdmin,
    getWebAuthIdToken: getWebAuthIdToken,
    buildDonateAuthAndAppCheckBannerState: buildDonateAuthAndAppCheckBannerState,
    classifyDeleteAccountOutcome: classifyDeleteAccountOutcome,
    callDeleteUserAccountEndpoint: callDeleteUserAccountEndpoint,
    getWebAppCheckToken: getWebAppCheckToken,
    buildFirestoreRequestHeaders: buildFirestoreRequestHeaders,
    parseGroundedVetSources: parseGroundedVetSources,
    requestServerSideVetAdvice: requestServerSideVetAdvice,
    normalizeAnimalCode: normalizeAnimalCode,
    extractCattleIdFromPath: extractCattleIdFromPath,
    extractAnimalCodeFromLocation: extractAnimalCodeFromLocation,
    resolveRoute: resolveRoute,
    buildFirestoreDocumentUrl: buildFirestoreDocumentUrl,
    buildCattleDocumentUrl: buildCattleDocumentUrl,
    buildCattleCollectionQueryUrl: buildCattleCollectionQueryUrl,
    buildCattleQueryPayload: buildCattleQueryPayload,
    buildFirebaseStorageMediaUrl: buildFirebaseStorageMediaUrl,
    parsePublicCattleDocument: parsePublicCattleDocument,
    fetchCattleRecordFromFirestore: fetchCattleRecordFromFirestore,
    buildWhatsAppShareUrl: buildWhatsAppShareUrl,
    isSafeHttpOrDataImageUrl: isSafeHttpOrDataImageUrl,
    buildWebUpiUri: buildWebUpiUri,
    validateWebDonationForm: validateWebDonationForm,
    isWebDonationReceiptUnlocked: isWebDonationReceiptUnlocked,
    formatWebDonationDonorName: formatWebDonationDonorName,
    buildDonationReceiptWhatsAppUrl: buildDonationReceiptWhatsAppUrl,
    defaultInitialWebPaymentConfig: defaultInitialWebPaymentConfig,
    isInitialKotakWebDefault: isInitialKotakWebDefault,
    parsePublicPaymentConfigDoc: parsePublicPaymentConfigDoc,
    hasWebOfficialUpiOrQr: hasWebOfficialUpiOrQr,
    hasWebAnyBankInfo: hasWebAnyBankInfo,
    isWebRazorpayConfigured: isWebRazorpayConfigured,
    fetchPublicPaymentConfigFromFirestore: fetchPublicPaymentConfigFromFirestore,
    submitWebDonationToServer: submitWebDonationToServer,
    verifyWebRazorpayPayment: verifyWebRazorpayPayment,
    checkWebDonationStatus: checkWebDonationStatus,
    buildRazorpayCheckoutOptions: buildRazorpayCheckoutOptions
  };

  if (typeof module !== 'undefined' && module.exports) {
    module.exports = helpers;
    return;
  }

  // Browser UI Controller
  var state = {
    lang: 'hi',
    routeView: 'home', // 'home' | 'donate' | 'cattle' | 'invalid_qr' | 'not_found' | 'delete_account'
    loading: false,
    card: null,
    errorKind: null, // 'invalid' | 'not_found' | 'not_found_cattle' | 'private' | 'offline' | 'general'
    animalCode: null,
    cattleId: null,
    lookupError: false,
    usingPlaceholderPhoto: true,
    activePhotoSrc: '/assets/default-cow.jpg',
    paymentConfig: parsePublicPaymentConfigDoc(null),
    donateMode: 'UPI',
    donateSubmitting: false,
    donateClientNonce: 'JBGS' + Date.now().toString(36).toUpperCase().slice(-8),
    donateActiveOrder: null,
    donateActivePayload: null,
    donatePendingConfirmPayload: null,
    donateReceipt: null,
    donatePending: null,
    deleteReauthVerified: false,
    deleteSubmitting: false,
    deleteAdminBlocked: false,
    deleteOutcome: null,
    deleteError: ''
  };

  var activeRequestToken = 0;

  function el(id) {
    return document.getElementById(id);
  }

  function setText(id, text) {
    var node = el(id);
    if (node) node.textContent = text;
  }

  function formatNumber(val) {
    if (!isFinite(val)) return '0';
    return Number.isInteger(val) ? String(val) : val.toFixed(1).replace(/\.0$/, '');
  }

  function formatAgeDob(card, dict) {
    var age = card.ageText;
    var dob = card.birthDate;
    if (age && dob) return age + ' (' + dob + ')';
    if (age) return age;
    if (dob) return dob;
    return dict.notRecorded;
  }

  function formatWeight(weightKg, dict) {
    if (weightKg && weightKg > 0) {
      return formatNumber(weightKg) + ' ' + dict.unitKg;
    }
    return dict.notRecorded;
  }

  function applyHealthBadgeStyle(healthStatus) {
    var badge = el('healthBadge');
    if (!badge) return;
    badge.classList.remove('health-healthy', 'health-care', 'health-alert');
    if (healthStatus === 'HEALTHY') {
      badge.classList.add('health-healthy');
    } else if (healthStatus === 'SICK') {
      badge.classList.add('health-alert');
    } else {
      badge.classList.add('health-care');
    }
  }

  function updatePhotoOverlayBadges(dict) {
    var notice = el('photoPlaceholderNotice');
    var zoomHint = el('photoZoomHint');
    if (notice) {
      notice.textContent = dict.photoPlaceholderNotice;
      notice.classList.toggle('hidden', !state.usingPlaceholderPhoto);
    }
    if (zoomHint) {
      zoomHint.textContent = dict.photoZoomHint;
      zoomHint.classList.toggle('hidden', state.usingPlaceholderPhoto);
    }
  }

  function configureCowPhoto(card) {
    var img = el('cowPhoto');
    if (!img) return;
    var candidates = [];
    if (card.photoUrl) candidates.push({ src: card.photoUrl, isPlaceholder: false });
    if (card.photoDataUrl && card.photoDataUrl !== card.photoUrl) {
      candidates.push({ src: card.photoDataUrl, isPlaceholder: false });
    }
    candidates.push({ src: '/assets/default-cow.jpg', isPlaceholder: true });

    var idx = 0;
    function applyCurrent() {
      var item = candidates[idx];
      state.usingPlaceholderPhoto = item.isPlaceholder;
      state.activePhotoSrc = item.src;
      updatePhotoOverlayBadges(I18N[state.lang] || I18N.hi);
      img.src = item.src;
    }

    img.onerror = function () {
      idx += 1;
      if (idx < candidates.length) {
        applyCurrent();
      } else {
        img.onerror = null;
      }
    };
    img.alt = card.name + ' (' + card.animalCode + ')';
    applyCurrent();
  }

  function openPhotoLightbox() {
    if (!state.card || state.usingPlaceholderPhoto) return;
    var modal = el('photoLightbox');
    var modalImg = el('lightboxImg');
    var caption = el('lightboxCaption');
    if (!modal || !modalImg) return;
    modalImg.src = state.activePhotoSrc;
    modalImg.alt = state.card.name + ' (' + state.card.animalCode + ')';
    if (caption) {
      caption.textContent = state.card.name + ' • ' + state.card.animalCode;
    }
    modal.classList.remove('hidden');
  }

  function closePhotoLightbox() {
    var modal = el('photoLightbox');
    if (modal) modal.classList.add('hidden');
  }

  function renderHealthHistory(card, dict) {
    var listEl = el('healthHistoryList');
    var emptyEl = el('healthHistoryEmpty');
    if (!listEl || !emptyEl) return;

    while (listEl.firstChild) {
      listEl.removeChild(listEl.firstChild);
    }

    var history = Array.isArray(card.healthHistory) ? card.healthHistory : [];
    if (history.length === 0) {
      emptyEl.textContent = dict.healthHistoryEmpty;
      emptyEl.classList.remove('hidden');
      return;
    }

    emptyEl.classList.add('hidden');
    for (var i = 0; i < history.length; i++) {
      var rec = history[i];
      var itemEl = document.createElement('article');
      itemEl.className = 'timeline-item';

      var topRow = document.createElement('div');
      topRow.className = 'timeline-item-top';

      var typeBadge = document.createElement('span');
      var typeClass = 'type-checkup';
      if (rec.recordType === 'VACCINATION') typeClass = 'type-vaccine';
      else if (rec.recordType === 'TREATMENT') typeClass = 'type-treatment';
      else if (rec.recordType === 'WEIGHT_CHECK') typeClass = 'type-weight';
      typeBadge.className = 'record-type-badge ' + typeClass;
      typeBadge.textContent = dict.recordTypeMap[rec.recordType] || rec.recordType;
      topRow.appendChild(typeBadge);

      if (rec.dateStr) {
        var dateSpan = document.createElement('span');
        dateSpan.className = 'timeline-date';
        dateSpan.textContent = rec.dateStr;
        topRow.appendChild(dateSpan);
      }
      itemEl.appendChild(topRow);

      if (rec.title) {
        var titleEl = document.createElement('h4');
        titleEl.className = 'timeline-title';
        titleEl.textContent = rec.title;
        itemEl.appendChild(titleEl);
      }

      var metaParts = [];
      if (rec.medicine) metaParts.push(dict.lblMedicine + ': ' + rec.medicine);
      if (rec.vetName) metaParts.push(dict.lblVetName + ': ' + rec.vetName);
      if (rec.weightKg > 0) metaParts.push(dict.lblWeightRecorded + ': ' + formatNumber(rec.weightKg) + ' ' + dict.unitKg);
      if (rec.nextFollowUpDate) metaParts.push(dict.lblFollowUp + ': ' + rec.nextFollowUpDate);

      if (metaParts.length > 0) {
        var metaWrap = document.createElement('div');
        metaWrap.className = 'timeline-meta';
        for (var m = 0; m < metaParts.length; m++) {
          var chip = document.createElement('span');
          chip.className = 'timeline-meta-chip';
          chip.textContent = metaParts[m];
          metaWrap.appendChild(chip);
        }
        itemEl.appendChild(metaWrap);
      }

      listEl.appendChild(itemEl);
    }
  }

  function renderFeedSummary(card, dict) {
    var dateEl = el('valFeedDate');
    var gridEl = el('feedMetricsGrid');
    var emptyEl = el('feedEmptyMsg');
    if (!gridEl || !emptyEl) return;

    setText('secFeed', dict.secFeed);
    setText('lblGreenFodder', dict.lblGreenFodder);
    setText('lblDryFodder', dict.lblDryFodder);
    setText('lblConcentrate', dict.lblConcentrate);
    setText('lblWaterLiters', dict.lblWaterLiters);
    setText('lblShedCleaned', dict.lblShedCleaned);

    var feed = card.feedSummary;
    if (!feed) {
      gridEl.classList.add('hidden');
      if (dateEl) dateEl.classList.add('hidden');
      emptyEl.textContent = dict.feedEmptyMsg;
      emptyEl.classList.remove('hidden');
      return;
    }

    emptyEl.classList.add('hidden');
    gridEl.classList.remove('hidden');
    if (dateEl) {
      if (feed.logDate) {
        dateEl.textContent = dict.feedDatePrefix + feed.logDate;
        dateEl.classList.remove('hidden');
      } else {
        dateEl.classList.add('hidden');
      }
    }

    setText('valGreenFodder', formatNumber(feed.greenFodderKg) + ' ' + dict.unitKg);
    setText('valDryFodder', formatNumber(feed.dryFodderBhusaKg) + ' ' + dict.unitKg);
    setText('valConcentrate', formatNumber(feed.concentrateKg) + ' ' + dict.unitKg);
    setText('valWaterLiters', formatNumber(feed.waterLiters) + ' ' + dict.unitLiters);
    setText('valShedCleaned', feed.shedCleaned ? dict.shedCleanedYes : dict.shedCleanedNo);
  }

  function renderQr(card) {
    var canvas = el('qrCanvas');
    if (!canvas || !root.JBGSQrCode) return;
    try {
      root.JBGSQrCode.renderToCanvas(canvas, card.qrUrl, {
        size: 160,
        quietZone: 3,
        darkColor: '#124B32',
        lightColor: '#FFFFFF'
      });
    } catch (_) {
      // Keep canvas clean if rendering fails
    }
  }

  function renderHomeContent(dict) {
    document.title = dict.homePageTitle;

    setText('homePortalTag', dict.homePortalTag);
    setText('homeTitle', dict.homeTitle);
    setText('homeSloganPrimary', dict.homeSloganPrimary);
    setText('homeSloganSecondary', dict.homeSloganSecondary);
    setText('homePillarText', dict.homePillarText);
    setText('homeLocationBadge', dict.homeLocationBadge);
    setText('homeLookupKicker', dict.homeLookupKicker);
    setText('homeLookupHeading', dict.homeLookupHeading);
    setText('homeLookupDesc', dict.homeLookupDesc);
    setText('homeLookupInputLabel', dict.homeLookupInputLabel);
    setText('lookupSubmitText', dict.lookupSubmitText);
    setText('homePhotoTitle', dict.homePhotoTitle);
    setText('homePhotoTag', dict.homePhotoTag);
    setText('featCard1Title', dict.featCard1Title);
    setText('featCard1Desc', dict.featCard1Desc);
    setText('featCard2Title', dict.featCard2Title);
    setText('featCard2Desc', dict.featCard2Desc);
    setText('featCard3Title', dict.featCard3Title);
    setText('featCard3Desc', dict.featCard3Desc);
    setText('guideKicker', dict.guideKicker);
    setText('guideHeading', dict.guideHeading);
    setText('step1Title', dict.step1Title);
    setText('step1Desc', dict.step1Desc);
    setText('step2Title', dict.step2Title);
    setText('step2Desc', dict.step2Desc);
    setText('step3Title', dict.step3Title);
    setText('step3Desc', dict.step3Desc);
    setText('homeFooterOrg', dict.homeFooterOrg);
    setText('homeFooterAddress', dict.homeFooterAddress);
    setText('homeFooterTag', dict.homeFooterTag);

    var input = el('animalCodeInput');
    if (input) input.placeholder = dict.homeLookupPlaceholder;

    var lookupErr = el('lookupErrorText');
    if (lookupErr) {
      lookupErr.textContent = state.lookupError ? dict.lookupInvalidMsg : '';
      lookupErr.classList.toggle('hidden', !state.lookupError);
    }
  }

  function renderDonatePage(dict) {
    document.title = dict.donHeroTitle;
    setText('donPortalBadge', dict.donPortalBadge);
    setText('donHeroTitle', dict.donHeroTitle);
    setText('donHeroSub', dict.donHeroSub);
    setText('donTrustPill', dict.donTrustPill);
    setText('donVerificationPolicyChip', dict.donPolicyChip);
    setText('donAmountHeading', dict.donAmountHeading);
    setText('donAmountLabel', dict.donAmountLabel);
    setText('donAnonymousLabel', dict.donAnonymousLabel);
    setText('donNameLabel', dict.donNameLabel);
    setText('donPhoneLabel', dict.donPhoneLabel);
    setText('donEmailLabel', dict.donEmailLabel);
    setText('donCityLabel', dict.donCityLabel);
    setText('donPurposeLabel', dict.donPurposeLabel);
    setText('donModeHeading', dict.donModeHeading);
    setText('donModeUpiBtn', dict.donModeUpiBtn);
    setText('donModeRazorpayBtn', dict.donModeRazorpayBtn);
    setText('donUtrLabel', dict.donUtrLabel);
    setText('donRazorpayNotice', dict.donRazorpayNotice);
    setText('donCopyUpiBtn', dict.donCopyUpi);
    setText('donUpiDeepLinkBtn', dict.donUpiOpenApp);
    setText('donQrDownloadBtn', dict.donQrDownload);
    setText('donQrShareBtn', dict.donQrShare);
    setText('donBankHeading', dict.donBankHeading);
    setText('donBankHolderLbl', dict.donBankHolderLbl);
    setText('donBankNameLbl', dict.donBankNameLbl);
    setText('donBankAccLbl', dict.donBankAccLbl);
    setText('donBankIfscLbl', dict.donBankIfscLbl);
    setText('donBankBranchLbl', dict.donBankBranchLbl);
    setText('donCopyAccBtn', dict.donCopyAcc);
    setText('donCopyIfscBtn', dict.donCopyIfsc);
    setText('donPendingTitle', dict.donPendingTitle);
    setText('donPendingBody', dict.donPendingBody);
    setText('donPendingRcptLbl', dict.donPendingRcptLbl);
    setText('donCheckStatusBtn', dict.donCheckStatusBtn);
    setText('donCancelOrderBtn', dict.donCancelOrderBtn);
    setText('donConfirmKicker', dict.donConfirmKicker);
    setText('donConfirmTitle', dict.donConfirmTitle);
    setText('donConfirmNote', dict.donConfirmNote);
    setText('donConfirmBackBtn', dict.donConfirmBackBtn);
    setText('donConfirmProceedBtn', dict.donConfirmProceedBtn);
    setText('rcptGoshalaTitle', dict.rcptGoshalaTitle);
    setText('rcptSubTitle', dict.rcptSubTitle);
    setText('rcptLblNo', dict.rcptLblNo);
    setText('rcptLblDate', dict.rcptLblDate);
    setText('rcptLblDonor', dict.rcptLblDonor);
    setText('rcptLblAmount', dict.rcptLblAmount);
    setText('rcptLblRef', dict.rcptLblRef);
    setText('rcptPrintBtn', dict.rcptPrintBtn);
    setText('rcptWhatsappBtn', dict.rcptWhatsappBtn);

    var banner = buildDonateAuthAndAppCheckBannerState(webAuthState.user, webAppCheckState, state.lang);
    var authBannerEl = el('donAuthBanner');
    if (authBannerEl) {
      authBannerEl.classList.toggle('don-auth-ready', banner.tone === 'ready');
      authBannerEl.classList.toggle('don-auth-warn', banner.tone !== 'ready');
      setText('donAuthStatusTitle', banner.title);
      setText('donAuthStatusMsg', banner.message);
      if (el('donGoogleSignInBtn')) {
        el('donGoogleSignInBtn').classList.toggle('hidden', !banner.showSignInBtn);
        el('donGoogleSignInBtn').textContent = banner.signInBtnText;
      }
      if (el('donSignOutBtn')) {
        el('donSignOutBtn').classList.toggle('hidden', !banner.showSignOutBtn);
        el('donSignOutBtn').textContent = banner.signOutBtnText;
      }
    }

    var isRazorpay = state.donateMode === 'RAZORPAY';
    var cfg = state.paymentConfig || {};
    var paymentsOn = cfg.paymentsEnabled !== false;
    var razorpayReady = isWebRazorpayConfigured(cfg);
    var amt = Number((el('donAmountInput') && el('donAmountInput').value) || 0);
    var presetGridEl = el('donPresetGrid');
    if (presetGridEl && presetGridEl.querySelectorAll) {
      var presetBtns = presetGridEl.querySelectorAll('[data-amount]');
      for (var pi = 0; pi < presetBtns.length; pi++) {
        var pVal = Number(presetBtns[pi].getAttribute('data-amount') || 0);
        presetBtns[pi].classList.toggle('active', amt > 0 && pVal === amt);
      }
    }
    var purpose = (el('donPurposeSelect') && el('donPurposeSelect').value) || 'GAU_SEVA';
    var hasVpa = Boolean(cfg.upiVpa && cfg.upiVpa.indexOf('@') !== -1);
    var hasUploadedQr = Boolean(cfg.upiQrImageUrl && /^https:\/\//i.test(cfg.upiQrImageUrl));
    var hasUpiOrQr = hasWebOfficialUpiOrQr(cfg);
    var hasBank = hasWebAnyBankInfo(cfg);

    if (el('donPaymentsPausedBox')) {
      el('donPaymentsPausedBox').classList.toggle('hidden', paymentsOn);
      if (!paymentsOn) setText('donPaymentsPausedBox', dict.donPaymentsPaused);
    }

    if (el('donModeUpiBtn')) el('donModeUpiBtn').classList.toggle('active', !isRazorpay);
    if (el('donModeRazorpayBtn')) el('donModeRazorpayBtn').classList.toggle('active', isRazorpay);
    if (el('donUpiPanel')) el('donUpiPanel').classList.toggle('hidden', !paymentsOn || isRazorpay);
    if (el('donRazorpayPanel')) el('donRazorpayPanel').classList.toggle('hidden', !paymentsOn || !isRazorpay);
    if (el('donSubmitBtn')) {
      el('donSubmitBtn').disabled = !paymentsOn || (isRazorpay ? !razorpayReady : !hasUpiOrQr);
    }
    if (!paymentsOn) {
      setText('donSubmitText', dict.donPaymentsPaused);
    } else if (isRazorpay) {
      if (!razorpayReady) {
        setText(
          'donRazorpayNotice',
          state.lang === 'en'
            ? 'Razorpay Online Gateway is safely disabled until merchant credentials and server secrets are configured. Please use UPI or the Goshala app meanwhile.'
            : 'ऑनलाइन पेमेंट गेटवे (Razorpay) अभी मर्चेंट Credentials मिलने तक सुरक्षित रूप से बंद (Disabled) है। कृपया UPI या ऐप माध्यम का उपयोग करें।'
        );
        setText('donSubmitText', state.lang === 'en' ? 'Gateway Disabled (Credentials Pending)' : 'पेमेंट गेटवे निष्क्रिय (Credentials प्रतीक्षारत)');
      } else {
        var modeTag = String(cfg.razorpayKeyId || '').indexOf('rzp_test_') === 0
          ? (state.lang === 'en' ? ' [Test Mode]' : ' [Test मोड]')
          : (state.lang === 'en' ? ' [Live Mode]' : ' [Live मोड]');
        setText('donRazorpayNotice', dict.donRazorpayNotice + modeTag);
        setText('donSubmitText', dict.donSubmitRazorpayText);
      }

      var activeOrd = state.donateActiveOrder;
      if (el('donDynamicQrWrap') && el('donDynamicQrImg')) {
        var showDynQr = Boolean(activeOrd && activeOrd.dynamicQrEnabled && isSafeHttpOrDataImageUrl(activeOrd.qrImageUrl));
        el('donDynamicQrWrap').classList.toggle('hidden', !showDynQr);
        if (showDynQr) {
          if (el('donDynamicQrImg').getAttribute('src') !== activeOrd.qrImageUrl) {
            el('donDynamicQrImg').setAttribute('src', activeOrd.qrImageUrl);
          }
          setText('donDynamicQrCaption', dict.donDynamicQrCaption + (activeOrd.qrId ? ' (' + activeOrd.qrId + ')' : ''));
        }
      }
      if (el('donGatewayActionRow')) {
        el('donGatewayActionRow').classList.toggle('hidden', !(activeOrd && activeOrd.orderId && activeOrd.donationId));
      }
    } else if (!hasUpiOrQr) {
      setText('donSubmitText', state.lang === 'en' ? 'Official UPI / QR Not Configured Yet' : 'आधिकारिक UPI / QR अभी सेट नहीं है');
    } else {
      setText('donSubmitText', dict.donSubmitText);
    }

    if (el('donUpiConfiguredBox')) el('donUpiConfiguredBox').classList.toggle('hidden', !(paymentsOn && hasUpiOrQr));
    var utrField = el('donUtrInput') && el('donUtrInput').closest ? el('donUtrInput').closest('.donate-field') : null;
    if (utrField) utrField.classList.toggle('hidden', !(paymentsOn && hasUpiOrQr));
    setText('donUpiNoticeBox', hasUpiOrQr ? dict.donUpiNoticeConfigured : dict.donUpiNoticeMissing);
    if (paymentsOn && hasUpiOrQr) {
      var upiHeaderText = hasVpa
        ? ('UPI ID: ' + cfg.upiVpa + ' (' + (cfg.upiPayeeName || 'Jay Bhole Gosala Samiti') + ')')
        : (cfg.upiPayeeName || 'Jay Bhole Gosala Samiti');
      setText('donUpiIdDisplay', upiHeaderText);
      var upiUri = hasVpa ? buildWebUpiUri(cfg.upiVpa, cfg.upiPayeeName, amt, purpose, state.donateClientNonce) : '';
      var qrDisplayUri = upiUri || (hasVpa ? buildWebUpiUri(cfg.upiVpa, cfg.upiPayeeName, 101, purpose, state.donateClientNonce) : '');
      if (el('donCopyUpiBtn')) {
        el('donCopyUpiBtn').classList.toggle('hidden', !hasVpa);
      }
      if (el('donUpiDeepLinkBtn')) {
        el('donUpiDeepLinkBtn').classList.toggle('hidden', !upiUri);
        if (upiUri) el('donUpiDeepLinkBtn').href = upiUri;
      }
      var uploadedQrFailed = false;
      var qCanvas = el('donUpiQrCanvas');
      if (qCanvas && root.JBGSQrCode && qrDisplayUri) {
        try {
          root.JBGSQrCode.renderToCanvas(qCanvas, qrDisplayUri, { size: 160, quietZone: 3, darkColor: '#124B32', lightColor: '#FFFFFF' });
        } catch (_) {}
      }
      var isKotakInitial = isInitialKotakWebDefault(cfg);
      var qrDisplayUrl = hasUploadedQr ? cfg.upiQrImageUrl : (isKotakInitial ? DEFAULT_INITIAL_QR_ASSET : '');
      if (el('donUploadedQrWrap') && el('donUploadedQrImg')) {
        var qrImgEl = el('donUploadedQrImg');
        el('donUploadedQrWrap').classList.toggle('hidden', !qrDisplayUrl);
        if (qrDisplayUrl) {
          qrImgEl.onerror = function () {
            uploadedQrFailed = true;
            el('donUploadedQrWrap').classList.add('hidden');
            if (el('donCanvasQrWrap')) el('donCanvasQrWrap').classList.toggle('hidden', !qrDisplayUri);
          };
          if (qrImgEl.getAttribute('src') !== qrDisplayUrl) {
            qrImgEl.setAttribute('src', qrDisplayUrl);
          }
        }
      }
      if (el('donCanvasQrWrap')) {
        el('donCanvasQrWrap').classList.toggle('hidden', (Boolean(qrDisplayUrl) && !uploadedQrFailed) || !qrDisplayUri);
      }
    }

    var bankBox = el('donBankDetailsBox');
    if (bankBox) {
      bankBox.classList.toggle('hidden', !(paymentsOn && hasBank));
      if (paymentsOn && hasBank) {
        setText('donBankHolderVal', cfg.bankAccountHolderName || '--');
        setText('donBankNameVal', cfg.bankName || '--');
        setText('donBankAccVal', cfg.bankAccountNumber || '--');
        setText('donBankIfscVal', cfg.bankIfscCode || '--');
        setText('donBankBranchVal', cfg.bankBranch || '--');
        if (el('donCopyAccBtn')) el('donCopyAccBtn').classList.toggle('hidden', !cfg.bankAccountNumber);
        if (el('donCopyIfscBtn')) el('donCopyIfscBtn').classList.toggle('hidden', !cfg.bankIfscCode);
      }
    }

    var pendingCard = el('donPendingCard');
    if (pendingCard) {
      pendingCard.classList.toggle('hidden', !state.donatePending);
      if (state.donatePending) {
        setText('donPendingRcptVal', (state.donatePending.receiptNumber || state.donatePending.donationId || '--') + ' (' + (state.donatePending.paymentStatus || 'PENDING_VERIFICATION') + ')');
      }
    }

    var rcptCard = el('donReceiptCard');
    if (rcptCard) {
      var unlocked = isWebDonationReceiptUnlocked(state.donateReceipt);
      rcptCard.classList.toggle('hidden', !unlocked);
      if (unlocked) {
        var r = state.donateReceipt;
        setText('rcptValNo', r.receiptNumber || r.id || '-');
        setText('rcptValDate', r.dateStr || '-');
        setText('rcptValDonor', formatWebDonationDonorName(r, state.lang));
        setText('rcptValAmount', '₹' + Math.round(Number(r.amountInr || 0)));
        setText('rcptValRef', r.paymentId || r.orderId || r.paymentProviderRef || '-');
        var waUrl = buildDonationReceiptWhatsAppUrl(r, state.lang);
        if (el('rcptWhatsappBtn') && waUrl) el('rcptWhatsappBtn').href = waUrl;
      }
    }
  }

  function renderPrivacyPage(dict) {
    document.title = dict.privacyPageTitle;
    if (el('privacyPortalBadge')) setText('privacyPortalBadge', dict.privacyPortalBadge);
    if (el('privacyHeroTitle')) setText('privacyHeroTitle', dict.privacyHeroTitle);
    if (el('privacyHeroSub')) setText('privacyHeroSub', dict.privacyHeroSub);
    if (el('privacyLangHint')) setText('privacyLangHint', dict.privacyLangHint);
    var isEn = state.lang === 'en';
    if (el('privacyLangHiBtn')) el('privacyLangHiBtn').classList.toggle('active', !isEn);
    if (el('privacyLangEnBtn')) el('privacyLangEnBtn').classList.toggle('active', isEn);
    if (el('privacyContentHi')) el('privacyContentHi').classList.toggle('hidden', isEn);
    if (el('privacyContentEn')) el('privacyContentEn').classList.toggle('hidden', !isEn);
  }

  function renderTermsPage(dict) {
    document.title = dict.termsPageTitle;
    if (el('termsPortalBadge')) setText('termsPortalBadge', dict.termsPortalBadge);
    if (el('termsHeroTitle')) setText('termsHeroTitle', dict.termsHeroTitle);
    if (el('termsHeroSub')) setText('termsHeroSub', dict.termsHeroSub);
    if (el('termsLangHint')) setText('termsLangHint', dict.termsLangHint);
    var isEn = state.lang === 'en';
    if (el('termsLangHiBtn')) el('termsLangHiBtn').classList.toggle('active', !isEn);
    if (el('termsLangEnBtn')) el('termsLangEnBtn').classList.toggle('active', isEn);
    if (el('termsContentHi')) el('termsContentHi').classList.toggle('hidden', isEn);
    if (el('termsContentEn')) el('termsContentEn').classList.toggle('hidden', !isEn);
  }

  function renderDeleteAccountPage(dict) {
    document.title = dict.delPageTitle;
    setText('delPortalBadge', dict.delPortalBadge);
    setText('delHeroTitle', dict.delHeroTitle);
    setText('delHeroSub', dict.delHeroSub);
    setText('delTrustPill', dict.delTrustPill);
    setText('delDeletedHeading', dict.delDeletedHeading);
    setText('delPreservedHeading', dict.delPreservedHeading);
    var isDelEn = state.lang === 'en';
    if (el('delDeletedBodyHi')) el('delDeletedBodyHi').classList.toggle('hidden', isDelEn);
    if (el('delDeletedBodyEn')) el('delDeletedBodyEn').classList.toggle('hidden', !isDelEn);
    if (el('delPreservedBodyHi')) el('delPreservedBodyHi').classList.toggle('hidden', isDelEn);
    if (el('delPreservedBodyEn')) el('delPreservedBodyEn').classList.toggle('hidden', !isDelEn);
    if (el('delOutcomeJobLabel')) {
      setText('delOutcomeJobLabel', isDelEn ? 'Reference / Job ID' : 'संदर्भ / जॉब ID');
    }
    setText('delPhaseNotice', dict.delPhaseNotice);
    setText('delSignedOutTitle', dict.delSignedOutTitle);
    setText('delSignedOutDesc', dict.delSignedOutDesc);
    setText('delGoogleSignInBtn', dict.delGoogleSignInBtn);
    setText('delOrDividerText', dict.delOrDividerText);
    setText('delEmailLabel', dict.delEmailLabel);
    setText('delPasswordLabel', dict.delPasswordLabel);
    setText('delEmailSignInBtn', dict.delEmailSignInBtn);
    setText('delUserBadgeTitle', dict.delUserBadgeTitle);
    setText('delSignOutBtn', dict.delSignOutBtn);
    setText('delAdminBlockedTitle', dict.delAdminBlockedTitle);
    setText('delAdminBlockedBody', dict.delAdminBlockedBody);
    setText('delReauthHeading', dict.delReauthHeading);
    setText('delReauthDesc', dict.delReauthDesc);
    setText('delReauthVerifiedText', dict.delReauthVerifiedText);
    setText('delReauthPasswordLabel', dict.delReauthPasswordLabel);
    setText('delReauthPasswordBtn', dict.delReauthPasswordBtn);
    setText('delReauthGoogleBtn', dict.delReauthGoogleBtn);
    setText('delConfirmWarningTitle', dict.delConfirmWarningTitle);
    setText('delConfirmWarningBody', dict.delConfirmWarningBody);
    setText('delConfirmCheckLabel', dict.delConfirmCheckLabel);
    setText('delExecuteBtn', state.deleteSubmitting ? dict.delDeletingText : dict.delExecuteBtn);
    setText('delRetryBtn', dict.delRetryBtn);
    setText('delResetFlowBtn', dict.delResetFlowBtn);
    setText('delOutcomeHomeBtn', dict.delOutcomeHomeBtn);

    var outcome = state.deleteOutcome;
    var outcomeCard = el('delOutcomeCard');
    var signedOutCard = el('delSignedOutCard');
    var signedInCard = el('delSignedInCard');
    var errEl = el('delFormError');

    if (errEl) {
      if (state.deleteError) {
        errEl.textContent = state.deleteError;
        errEl.classList.remove('hidden');
      } else {
        errEl.classList.add('hidden');
      }
    }

    if (outcome && outcome.shouldSignOut) {
      if (signedOutCard) signedOutCard.classList.add('hidden');
      if (signedInCard) signedInCard.classList.add('hidden');
      if (outcomeCard) {
        outcomeCard.classList.remove('hidden', 'del-outcome-success', 'del-outcome-warn', 'del-outcome-danger');
        if (outcome.outcomeKind === 'completed') {
          outcomeCard.classList.add('del-outcome-success');
          setText('delOutcomeTitle', state.lang === 'en' ? 'Account Permanently Deleted' : 'खाता सफलतापूर्वक हटा दिया गया');
        } else if (outcome.outcomeKind === 'pending_retryable') {
          outcomeCard.classList.add('del-outcome-warn');
          setText('delOutcomeTitle', state.lang === 'en' ? 'Account Locked — Server Cleanup Scheduled' : 'खाता लॉक — सर्वर पर सफाई निर्धारित');
        } else {
          outcomeCard.classList.add('del-outcome-warn');
          setText('delOutcomeTitle', state.lang === 'en' ? 'Account Disabled — Escalated to Administrator' : 'खाता बंद — प्रशासक समीक्षा हेतु भेजा गया');
        }
        setText('delOutcomeBody', outcome.message || '');
        if (outcome.jobId && el('delOutcomeJobRow')) {
          setText('delOutcomeJobVal', outcome.jobId);
          el('delOutcomeJobRow').classList.remove('hidden');
        } else if (el('delOutcomeJobRow')) {
          el('delOutcomeJobRow').classList.add('hidden');
        }
        if (el('delRetryBtn')) el('delRetryBtn').classList.add('hidden');
        if (el('delResetFlowBtn')) el('delResetFlowBtn').classList.remove('hidden');
      }
      return;
    }

    var user = webAuthState.user || (webAuthState.authInstance && webAuthState.authInstance.currentUser) || null;
    if (!user) {
      if (signedOutCard) signedOutCard.classList.remove('hidden');
      if (signedInCard) signedInCard.classList.add('hidden');
      if (outcome) {
        if (outcomeCard) {
          outcomeCard.classList.remove('hidden', 'del-outcome-success', 'del-outcome-warn');
          outcomeCard.classList.add('del-outcome-danger');
          setText('delOutcomeTitle', state.lang === 'en' ? 'Error' : 'त्रुटि');
          setText('delOutcomeBody', outcome.message || '');
          if (el('delOutcomeJobRow')) el('delOutcomeJobRow').classList.add('hidden');
          if (el('delRetryBtn')) el('delRetryBtn').classList.remove('hidden');
          if (el('delResetFlowBtn')) el('delResetFlowBtn').classList.remove('hidden');
        }
      } else if (outcomeCard) {
        outcomeCard.classList.add('hidden');
      }
      return;
    }

    if (signedOutCard) signedOutCard.classList.add('hidden');
    if (signedInCard) signedInCard.classList.remove('hidden');

    setText('delUserEmailText', user.email || user.displayName || user.uid);
    var pKind = resolveWebAuthProviderKind(user);
    var pBadgeText = pKind === 'google.com'
      ? (state.lang === 'en' ? 'Google Account' : 'Google खाता')
      : pKind === 'password'
        ? (state.lang === 'en' ? 'Email/Password' : 'ईमेल/पासवर्ड')
        : pKind === 'both'
          ? (state.lang === 'en' ? 'Google + Password' : 'Google + पासवर्ड')
          : '';
    setText('delUserProviderBadge', pBadgeText);

    if (state.deleteAdminBlocked) {
      if (el('delAdminBlockedCard')) el('delAdminBlockedCard').classList.remove('hidden');
      if (el('delEligibleFlowBox')) el('delEligibleFlowBox').classList.add('hidden');
    } else {
      if (el('delAdminBlockedCard')) el('delAdminBlockedCard').classList.add('hidden');
      if (el('delEligibleFlowBox')) el('delEligibleFlowBox').classList.remove('hidden');

      var showPwd = pKind === 'password' || pKind === 'both';
      var showGgl = pKind === 'google.com' || pKind === 'both';
      if (el('delReauthPasswordWrap')) el('delReauthPasswordWrap').classList.toggle('hidden', !showPwd);
      if (el('delReauthGoogleWrap')) el('delReauthGoogleWrap').classList.toggle('hidden', !showGgl);

      if (el('delReauthVerifiedBanner')) el('delReauthVerifiedBanner').classList.toggle('hidden', !state.deleteReauthVerified);
      if (el('delConfirmBox')) el('delConfirmBox').classList.toggle('hidden', !state.deleteReauthVerified);
      if (el('delExecuteBtn')) {
        var isChecked = Boolean(el('delConfirmCheckbox') && el('delConfirmCheckbox').checked);
        el('delExecuteBtn').disabled = !isChecked || state.deleteSubmitting;
      }
    }

    if (outcome) {
      if (outcomeCard) {
        outcomeCard.classList.remove('hidden', 'del-outcome-success', 'del-outcome-warn');
        outcomeCard.classList.add('del-outcome-danger');
        setText('delOutcomeTitle', state.lang === 'en' ? 'Error' : 'त्रुटि');
        setText('delOutcomeBody', outcome.message || '');
        if (el('delOutcomeJobRow')) el('delOutcomeJobRow').classList.add('hidden');
        if (el('delRetryBtn')) el('delRetryBtn').classList.remove('hidden');
        if (el('delResetFlowBtn')) el('delResetFlowBtn').classList.remove('hidden');
      }
    } else if (outcomeCard) {
      outcomeCard.classList.add('hidden');
    }
  }

  function hideAllViews() {
    el('homeDashboard').classList.add('hidden');
    if (el('donateSection')) el('donateSection').classList.add('hidden');
    if (el('privacySection')) el('privacySection').classList.add('hidden');
    if (el('termsSection')) el('termsSection').classList.add('hidden');
    if (el('deleteAccountSection')) el('deleteAccountSection').classList.add('hidden');
    el('loadingState').classList.add('hidden');
    el('errorState').classList.add('hidden');
    el('cowCard').classList.add('hidden');
    el('actionBar').classList.add('hidden');
    el('printNote').classList.add('hidden');
    closePhotoLightbox();
  }

  function renderUI() {
    var dict = I18N[state.lang] || I18N.hi;
    document.documentElement.lang = state.lang;

    el('langHiBtn').classList.toggle('active', state.lang === 'hi');
    el('langEnBtn').classList.toggle('active', state.lang === 'en');

    setText('toolbarBrand', dict.toolbarBrand);
    setText('navDonateText', dict.navDonateText);
    if (el('navPrivacyText')) setText('navPrivacyText', dict.navPrivacyText);
    if (el('navTermsText')) setText('navTermsText', dict.navTermsText);
    if (el('navDeleteAccountText')) setText('navDeleteAccountText', dict.navDeleteAccountText);
    if (el('homeHomeLink')) setText('homeHomeLink', dict.homeHomeLinkText);
    if (el('homePrivacyLink')) setText('homePrivacyLink', dict.homePrivacyLinkText);
    if (el('homeTermsLink')) setText('homeTermsLink', dict.homeTermsLinkText);
    if (el('homeDeleteAccountLink')) setText('homeDeleteAccountLink', dict.homeDeleteAccountLinkText);
    if (el('footerHomeLink')) setText('footerHomeLink', dict.homeHomeLinkText);
    if (el('footerPrivacyLink')) setText('footerPrivacyLink', dict.homePrivacyLinkText);
    if (el('footerTermsLink')) setText('footerTermsLink', dict.homeTermsLinkText);
    if (el('footerDeleteAccountLink')) setText('footerDeleteAccountLink', dict.homeDeleteAccountLinkText);
    if (el('siteFooterMeta')) setText('siteFooterMeta', dict.siteFooterMeta);
    setText('homeDonateCtaText', dict.homeDonateCtaText);
    setText('backHomeNavText', dict.backHomeNav);
    setText('offlineBannerText', dict.offlineBanner);
    setText('offlineRetryBtn', dict.btnRetry);
    setText('loadingTitle', dict.loadingTitle);
    setText('loadingSubtitle', dict.loadingSubtitle);
    setText('retryBtn', dict.btnRetry);
    setText('errorHomeBtn', dict.btnGoHome);

    el('backHomeNavBtn').classList.toggle('hidden', state.routeView === 'home');
    if (el('siteFooter')) el('siteFooter').classList.toggle('hidden', state.routeView === 'home');

    hideAllViews();

    // 1. Home Dashboard Route (/)
    if (state.routeView === 'home') {
      renderHomeContent(dict);
      el('homeDashboard').classList.remove('hidden');
      return;
    }

    // 1b. Online Donation Route (/donate)
    if (state.routeView === 'donate') {
      renderDonatePage(dict);
      if (el('donateSection')) el('donateSection').classList.remove('hidden');
      return;
    }

    // 1c. Privacy Policy Route (/privacy-policy or /privacy)
    if (state.routeView === 'privacy') {
      renderPrivacyPage(dict);
      if (el('privacySection')) el('privacySection').classList.remove('hidden');
      return;
    }

    // 1c2. Terms of Service Route (/terms-of-service or /terms)
    if (state.routeView === 'terms') {
      renderTermsPage(dict);
      if (el('termsSection')) el('termsSection').classList.remove('hidden');
      return;
    }

    // 1d. Delete Account Route (/delete-account)
    if (state.routeView === 'delete_account') {
      renderDeleteAccountPage(dict);
      if (el('deleteAccountSection')) el('deleteAccountSection').classList.remove('hidden');
      return;
    }

    // 2. Loading State for valid /cattle/{id}
    if (state.loading) {
      el('loadingState').classList.remove('hidden');
      return;
    }

    // 3. Error / Invalid QR / Not Found State
    if (state.errorKind) {
      el('errorState').classList.remove('hidden');
      var showRetry =
        state.errorKind === 'offline' ||
        state.errorKind === 'general' ||
        state.errorKind === 'private' ||
        state.errorKind === 'not_found_cattle';
      el('retryBtn').classList.toggle('hidden', !showRetry);

      var codeLabel = state.animalCode || state.cattleId || '--';
      if (state.errorKind === 'invalid') {
        document.title = dict.errInvalidTitle + ' — ' + dict.toolbarBrand;
        setText('errorIcon', '?');
        setText('errorTitle', dict.errInvalidTitle);
        setText('errorMessage', dict.errInvalidBody);
      } else if (state.errorKind === 'not_found_cattle') {
        document.title = dict.errCattleNotFoundTitle + ' — ' + dict.toolbarBrand;
        setText('errorIcon', '404');
        setText('errorTitle', dict.errCattleNotFoundTitle);
        setText('errorMessage', dict.errCattleNotFoundBody.replace('{code}', codeLabel));
      } else if (state.errorKind === 'not_found') {
        document.title = dict.errNotFoundTitle + ' — ' + dict.toolbarBrand;
        setText('errorIcon', '404');
        setText('errorTitle', dict.errNotFoundTitle);
        setText('errorMessage', dict.errNotFoundBody);
      } else if (state.errorKind === 'private') {
        document.title = dict.errPrivateTitle + ' — ' + dict.toolbarBrand;
        setText('errorIcon', '🔒');
        setText('errorTitle', dict.errPrivateTitle);
        setText('errorMessage', dict.errPrivateBody.replace('{code}', codeLabel));
      } else if (state.errorKind === 'offline') {
        document.title = dict.errOfflineTitle + ' — ' + dict.toolbarBrand;
        setText('errorIcon', '⚡');
        setText('errorTitle', dict.errOfflineTitle);
        setText('errorMessage', dict.errOfflineBody);
      } else {
        document.title = dict.errGeneralTitle + ' — ' + dict.toolbarBrand;
        setText('errorIcon', '!');
        setText('errorTitle', dict.errGeneralTitle);
        setText('errorMessage', dict.errGeneralBody);
      }
      return;
    }

    // 4. Verified Full Cattle Profile (/cattle/{validCattleId})
    if (!state.card) return;

    var card = state.card;
    var isEn = state.lang === 'en';
    var goshalaName = isEn ? card.goshalaNameEn : card.goshalaNameHi;
    var goshalaAddr = isEn ? card.goshalaAddressEn : card.goshalaAddressHi;
    var categoryText = dict.categoryMap[card.category] || card.category;
    var sexText = dict.sexMap[card.sex] || card.sex;
    var healthText = dict.healthMap[card.healthStatus] || card.healthStatus;

    document.title = card.name + ' (' + card.animalCode + ') — ' + dict.pageTitlePrefix;

    el('cowCard').classList.remove('hidden');
    el('actionBar').classList.remove('hidden');
    el('printNote').classList.remove('hidden');

    setText('goshalaName', goshalaName);
    setText('cardTitleSub', dict.cardTitleSub);
    setText('goshalaAddressHeader', goshalaAddr);
    setText('chipKicker', dict.chipKicker);
    setText('headerAnimalCode', card.animalCode);

    setText('verifiedText', dict.verifiedText);
    setText('healthBadge', healthText);
    applyHealthBadgeStyle(card.healthStatus);

    var sponsorPill = el('sponsorRibbonBadge');
    if (sponsorPill) {
      if (card.sponsorshipAvailable) {
        sponsorPill.textContent = dict.sponsorBadgeText;
        sponsorPill.classList.remove('hidden');
      } else {
        sponsorPill.classList.add('hidden');
      }
    }

    // Top Photo Hero Overlay
    setText('photoCowName', card.name);
    setText('photoCowCode', card.animalCode);
    setText('photoCowType', categoryText);
    var breedChip = el('photoCowBreed');
    if (breedChip) {
      if (card.breed) {
        breedChip.textContent = card.breed;
        breedChip.classList.remove('hidden');
      } else {
        breedChip.classList.add('hidden');
      }
    }
    updatePhotoOverlayBadges(dict);

    // Core Identity Grid
    setText('cowName', card.name);
    setText('cowCodePill', card.animalCode);
    setText('secIdentity', dict.secIdentity);
    setText('lblAnimalCode', dict.lblAnimalCode);
    setText('valAnimalCode', card.animalCode);
    setText('lblCategory', dict.lblCategory);
    setText('valCategory', categoryText);
    setText('lblBreed', dict.lblBreed);
    setText('valBreed', card.breed || dict.notRecorded);
    setText('lblAgeDob', dict.lblAgeDob);
    setText('valAgeDob', formatAgeDob(card, dict));
    setText('lblSex', dict.lblSex);
    setText('valSex', sexText);
    setText('lblColour', dict.lblColour);
    setText('valColour', card.colour || dict.notRecorded);
    setText('lblWeight', dict.lblWeight);
    setText('valWeight', formatWeight(card.weightKg, dict));
    setText('lblEntryDate', dict.lblEntryDate);
    setText('valEntryDate', card.entryDate || dict.notRecorded);
    setText('lblShedNumber', dict.lblShedNumber);
    setText('valShedNumber', card.shedNumber || dict.notRecorded);

    // Health, Vaccination & Treatment Timeline
    setText('secHealth', dict.secHealth);
    setText('lblHealthStatus', dict.lblHealthStatus);
    setText('valHealthStatus', healthText);
    setText('lblLastCheckup', dict.lblLastCheckup);
    setText('valLastCheckup', card.lastHealthCheckup || dict.notRecorded);
    setText('lblVaccination', dict.lblVaccination);
    setText('valVaccination', card.vaccinationSummary || dict.notRecorded);
    setText('lblHealthTimeline', dict.lblHealthTimeline);
    renderHealthHistory(card, dict);

    // Fodder & Daily Care
    renderFeedSummary(card, dict);

    // Identification Marks, Sponsorship, Goshala Info & QR Code
    setText('secCare', dict.secCare);
    setText('lblIdentMarks', dict.lblIdentMarks);
    setText('valIdentMarks', card.identificationMarks || dict.notRecorded);
    setText('lblSponsorship', dict.lblSponsorship);
    var sponsorshipText = dict.sponsorNotAvailable;
    if (card.sponsorshipAvailable) {
      sponsorshipText = card.monthlySupportInr > 0
        ? dict.sponsorMonthlyFormat.replace('{amount}', String(card.monthlySupportInr))
        : dict.sponsorAvailableYes;
    }
    setText('valSponsorship', sponsorshipText);
    setText('lblGoshalaFull', dict.lblGoshalaFull);
    setText('valGoshalaFull', goshalaName + ', ' + goshalaAddr);

    setText('qrLabel', dict.qrLabel);
    setText('qrAnimalCode', card.animalCode);
    setText('qrHint', dict.qrHint);

    setText('footerVerified', dict.footerVerified);
    setText('footerUrl', card.qrUrl);

    el('printBtn').querySelector('span').textContent = dict.btnPrint;
    el('pdfBtn').querySelector('span').textContent = dict.btnPdf;
    var waBtn = el('whatsappBtn');
    waBtn.querySelector('span').textContent = dict.btnWhatsapp;
    waBtn.href = buildWhatsAppShareUrl(card, state.lang);
    setText('printNote', dict.printNote);
  }

  function updateOfflineBanner() {
    var offline = typeof navigator !== 'undefined' && navigator.onLine === false;
    el('offlineBanner').classList.toggle('hidden', !offline);
  }

  function navigateTo(path) {
    if (window.location.pathname + window.location.search !== path) {
      window.history.pushState({}, '', path);
    }
    handleRouteChange();
  }

  async function fetchCattleCard(cattleId, animalCode) {
    var reqToken = ++activeRequestToken;
    state.loading = true;
    state.errorKind = null;
    state.card = null;
    state.cattleId = cattleId;
    state.animalCode = animalCode || normalizeAnimalCode(cattleId);
    renderUI();

    if (typeof navigator !== 'undefined' && navigator.onLine === false) {
      if (reqToken !== activeRequestToken) return;
      state.loading = false;
      state.errorKind = 'offline';
      renderUI();
      return;
    }

    try {
      var result = await fetchCattleRecordFromFirestore(cattleId);
      if (reqToken !== activeRequestToken) return;

      if (result.status !== 'ok' || !result.card) {
        state.loading = false;
        state.errorKind = result.status || 'general';
        renderUI();
        return;
      }

      state.loading = false;
      state.card = result.card;
      state.animalCode = result.card.animalCode;
      configureCowPhoto(result.card);
      renderQr(result.card);
      renderUI();
    } catch (_) {
      if (reqToken !== activeRequestToken) return;
      state.loading = false;
      state.errorKind = (typeof navigator !== 'undefined' && navigator.onLine === false) ? 'offline' : 'general';
      renderUI();
    }
  }

  function handleRouteChange() {
    updateOfflineBanner();
    activeRequestToken += 1;
    state.lookupError = false;

    var resolved = resolveRoute(window.location.pathname, window.location.search);
    state.routeView = resolved.view;
    state.animalCode = resolved.animalCode;
    state.cattleId = resolved.cattleId;
    state.card = null;
    state.loading = false;

    if (resolved.view === 'home') {
      state.errorKind = null;
      renderUI();
      return;
    }

    if (resolved.view === 'donate') {
      state.errorKind = null;
      renderUI();
      fetchPublicPaymentConfigFromFirestore().then(function (cfg) {
        state.paymentConfig = cfg;
        if (state.routeView === 'donate') renderUI();
      });
      return;
    }

    if (resolved.view === 'privacy') {
      state.errorKind = null;
      renderUI();
      return;
    }

    if (resolved.view === 'terms') {
      state.errorKind = null;
      renderUI();
      return;
    }

    if (resolved.view === 'delete_account') {
      state.errorKind = null;
      if (webAuthState.user) {
        checkWebUserIsAdmin(webAuthState.user).then(function (isAdmin) {
          state.deleteAdminBlocked = Boolean(isAdmin);
          if (state.routeView === 'delete_account') renderUI();
        });
      }
      renderUI();
      return;
    }

    if (resolved.view === 'invalid_qr') {
      state.errorKind = 'invalid';
      renderUI();
      return;
    }

    if (resolved.view === 'not_found') {
      state.errorKind = 'not_found';
      renderUI();
      return;
    }

    // resolved.view === 'cattle' with validated resolved.cattleId
    fetchCattleCard(resolved.cattleId, resolved.animalCode);
  }

  function bindEvents() {
    el('langHiBtn').addEventListener('click', function () {
      state.lang = 'hi';
      renderUI();
    });
    el('langEnBtn').addEventListener('click', function () {
      state.lang = 'en';
      renderUI();
    });

    el('brandHomeLink').addEventListener('click', function (evt) {
      evt.preventDefault();
      navigateTo('/');
    });
    if (el('navDonateBtn')) {
      el('navDonateBtn').addEventListener('click', function (evt) {
        evt.preventDefault();
        navigateTo('/donate');
      });
    }
    if (el('navPrivacyBtn')) {
      el('navPrivacyBtn').addEventListener('click', function (evt) {
        evt.preventDefault();
        navigateTo(PRIVACY_POLICY_PATH);
      });
    }
    if (el('navTermsBtn')) {
      el('navTermsBtn').addEventListener('click', function (evt) {
        evt.preventDefault();
        navigateTo(TERMS_OF_SERVICE_PATH);
      });
    }
    if (el('navDeleteAccountBtn')) {
      el('navDeleteAccountBtn').addEventListener('click', function (evt) {
        evt.preventDefault();
        navigateTo(DELETE_ACCOUNT_PATH);
      });
    }
    var homeNavIds = ['homeHomeLink', 'footerHomeLink', 'termsHomeUrlHi', 'termsHomeUrlEn'];
    homeNavIds.forEach(function (id) {
      if (el(id)) {
        el(id).addEventListener('click', function (evt) {
          evt.preventDefault();
          navigateTo('/');
        });
      }
    });
    var privacyNavIds = ['homePrivacyLink', 'footerPrivacyLink', 'termsPrivacyLinkHi', 'termsPrivacyLinkEn', 'termsPrivacyUrlHi', 'termsPrivacyUrlEn'];
    privacyNavIds.forEach(function (id) {
      if (el(id)) {
        el(id).addEventListener('click', function (evt) {
          evt.preventDefault();
          navigateTo(PRIVACY_POLICY_PATH);
        });
      }
    });
    var termsNavIds = ['homeTermsLink', 'footerTermsLink', 'privacyTermsLinkHi', 'privacyTermsLinkEn'];
    termsNavIds.forEach(function (id) {
      if (el(id)) {
        el(id).addEventListener('click', function (evt) {
          evt.preventDefault();
          navigateTo(TERMS_OF_SERVICE_PATH);
        });
      }
    });
    var deleteNavIds = ['homeDeleteAccountLink', 'footerDeleteAccountLink', 'privacyDeleteLinkHi', 'privacyDeleteLinkEn', 'termsDeleteLinkHi', 'termsDeleteLinkEn'];
    deleteNavIds.forEach(function (id) {
      if (el(id)) {
        el(id).addEventListener('click', function (evt) {
          evt.preventDefault();
          navigateTo(DELETE_ACCOUNT_PATH);
        });
      }
    });
    if (el('privacyLangHiBtn')) {
      el('privacyLangHiBtn').addEventListener('click', function () {
        state.lang = 'hi';
        renderUI();
      });
    }
    if (el('privacyLangEnBtn')) {
      el('privacyLangEnBtn').addEventListener('click', function () {
        state.lang = 'en';
        renderUI();
      });
    }
    if (el('termsLangHiBtn')) {
      el('termsLangHiBtn').addEventListener('click', function () {
        state.lang = 'hi';
        renderUI();
      });
    }
    if (el('termsLangEnBtn')) {
      el('termsLangEnBtn').addEventListener('click', function () {
        state.lang = 'en';
        renderUI();
      });
    }
    if (el('homeDonateCtaBtn')) {
      el('homeDonateCtaBtn').addEventListener('click', function (evt) {
        evt.preventDefault();
        navigateTo('/donate');
      });
    }
    el('backHomeNavBtn').addEventListener('click', function () {
      navigateTo('/');
    });
    el('errorHomeBtn').addEventListener('click', function () {
      navigateTo('/');
    });

    el('cattleLookupForm').addEventListener('submit', function (evt) {
      evt.preventDefault();
      var input = el('animalCodeInput');
      var rawInput = input ? input.value.trim() : '';
      var normalized = normalizeAnimalCode(rawInput);
      var targetId = normalized || (CATTLE_ID_REGEX.test(rawInput) ? rawInput : null);
      if (!targetId) {
        state.lookupError = true;
        renderUI();
        if (input) input.focus();
        return;
      }
      state.lookupError = false;
      input.value = targetId;
      navigateTo('/cattle/' + encodeURIComponent(targetId));
    });

    el('animalCodeInput').addEventListener('input', function () {
      if (state.lookupError) {
        state.lookupError = false;
        renderUI();
      }
    });

    // Donation page event bindings
    var presetGrid = el('donPresetGrid');
    if (presetGrid) {
      presetGrid.addEventListener('click', function (evt) {
        var btn = evt.target && evt.target.closest ? evt.target.closest('[data-amount]') : null;
        if (!btn) return;
        var val = btn.getAttribute('data-amount');
        if (el('donAmountInput')) el('donAmountInput').value = val;
        var chips = presetGrid.querySelectorAll('.amount-chip');
        for (var i = 0; i < chips.length; i++) {
          chips[i].classList.toggle('active', chips[i] === btn);
        }
        renderUI();
      });
    }
    if (el('donAmountInput')) {
      el('donAmountInput').addEventListener('input', function () {
        renderUI();
      });
    }
    if (el('donPurposeSelect')) {
      el('donPurposeSelect').addEventListener('change', function () {
        renderUI();
      });
    }
    if (el('donAnonymousCheckbox')) {
      el('donAnonymousCheckbox').addEventListener('change', function (evt) {
        var anon = Boolean(evt.target.checked);
        if (el('donNameWrap')) el('donNameWrap').classList.toggle('hidden', anon);
        if (el('donCityWrap')) el('donCityWrap').classList.toggle('hidden', anon);
      });
    }
    if (el('donModeUpiBtn')) {
      el('donModeUpiBtn').addEventListener('click', function () {
        state.donateMode = 'UPI';
        renderUI();
      });
    }
    if (el('donModeRazorpayBtn')) {
      el('donModeRazorpayBtn').addEventListener('click', function () {
        state.donateMode = 'RAZORPAY';
        renderUI();
      });
    }
    if (el('rcptPrintBtn')) {
      el('rcptPrintBtn').addEventListener('click', function () {
        window.print();
      });
    }
    if (el('donGoogleSignInBtn')) {
      el('donGoogleSignInBtn').addEventListener('click', async function () {
        if (!webAuthState.initialized || typeof webAuthState.signInWithPopupFn !== 'function') {
          setText(
            'donFormError',
            state.lang === 'en'
              ? 'Google Sign-In SDK is still loading or unavailable on this origin.'
              : 'Google साइन-इन SDK अभी लोड हो रहा है या इस डोमेन पर उपलब्ध नहीं है।'
          );
          if (el('donFormError')) el('donFormError').classList.remove('hidden');
          return;
        }
        try {
          var res = await webAuthState.signInWithPopupFn(webAuthState.authInstance, webAuthState.googleProvider);
          webAuthState.user = (res && res.user) || webAuthState.authInstance.currentUser || null;
          if (el('donFormError')) el('donFormError').classList.add('hidden');
          renderUI();
        } catch (err) {
          setText('donFormError', (err && err.message) || 'Google Sign-In failed');
          if (el('donFormError')) el('donFormError').classList.remove('hidden');
        }
      });
    }
    if (el('donSignOutBtn')) {
      el('donSignOutBtn').addEventListener('click', async function () {
        if (webAuthState.initialized && typeof webAuthState.signOutFn === 'function') {
          try {
            await webAuthState.signOutFn(webAuthState.authInstance);
          } catch (_) {}
        }
        webAuthState.user = null;
        renderUI();
      });
    }
    if (el('donCopyUpiBtn')) {
      el('donCopyUpiBtn').addEventListener('click', function () {
        var vpa = (state.paymentConfig && state.paymentConfig.upiVpa) || '';
        if (vpa && navigator.clipboard && navigator.clipboard.writeText) {
          navigator.clipboard.writeText(vpa).then(function () {
            var d = I18N[state.lang] || I18N.hi;
            setText('donCopyUpiBtn', d.donCopyUpiDone);
            setTimeout(function () {
              setText('donCopyUpiBtn', (I18N[state.lang] || I18N.hi).donCopyUpi);
            }, 1800);
          }).catch(function () {});
        }
      });
    }
    if (el('donQrDownloadBtn')) {
      el('donQrDownloadBtn').addEventListener('click', async function () {
        var cfg = state.paymentConfig || {};
        var link = document.createElement('a');
        link.download = 'JayBholeGoshala_UPI_QR.png';
        var qrFetchUrl = (cfg.upiQrImageUrl && /^https:\/\//i.test(cfg.upiQrImageUrl))
          ? cfg.upiQrImageUrl
          : (isInitialKotakWebDefault(cfg) ? DEFAULT_INITIAL_QR_ASSET : '');
        if (qrFetchUrl) {
          try {
            var res = await fetch(qrFetchUrl);
            var blob = await res.blob();
            link.href = URL.createObjectURL(blob);
            link.click();
            return;
          } catch (_) {
            if (/^https:\/\//i.test(qrFetchUrl)) {
              window.open(qrFetchUrl, '_blank', 'noopener');
              return;
            }
          }
        }
        var qCanvas = el('donUpiQrCanvas');
        if (qCanvas && typeof qCanvas.toDataURL === 'function') {
          link.href = qCanvas.toDataURL('image/png');
          link.click();
        }
      });
    }
    if (el('donQrShareBtn')) {
      el('donQrShareBtn').addEventListener('click', async function () {
        var cfg = state.paymentConfig || {};
        var lines = [
          cfg.upiPayeeName || 'Jay Bhole Gosala Samiti',
          cfg.upiVpa ? ('UPI ID: ' + cfg.upiVpa) : '',
          cfg.bankAccountNumber ? ('Bank: ' + (cfg.bankName || '') + ' | A/C: ' + cfg.bankAccountNumber + ' | IFSC: ' + (cfg.bankIfscCode || '')) : '',
          PUBLIC_HOSTING_ORIGIN + '/donate'
        ].filter(Boolean);
        var shareText = lines.join('\n');
        if (typeof navigator !== 'undefined' && typeof navigator.share === 'function') {
          try {
            await navigator.share({
              title: 'Jay Bhole Gosala Samiti — Donation QR',
              text: shareText,
              url: cfg.upiQrImageUrl && /^https:\/\//i.test(cfg.upiQrImageUrl) ? cfg.upiQrImageUrl : (PUBLIC_HOSTING_ORIGIN + '/donate')
            });
            return;
          } catch (_) {}
        }
        window.open('https://wa.me/?text=' + encodeURIComponent(shareText), '_blank', 'noopener');
      });
    }
    if (el('donCopyAccBtn')) {
      el('donCopyAccBtn').addEventListener('click', function () {
        var acc = (state.paymentConfig && state.paymentConfig.bankAccountNumber) || '';
        if (acc && navigator.clipboard && navigator.clipboard.writeText) {
          navigator.clipboard.writeText(acc).catch(function () {});
        }
      });
    }
    if (el('donCopyIfscBtn')) {
      el('donCopyIfscBtn').addEventListener('click', function () {
        var ifsc = (state.paymentConfig && state.paymentConfig.bankIfscCode) || '';
        if (ifsc && navigator.clipboard && navigator.clipboard.writeText) {
          navigator.clipboard.writeText(ifsc).catch(function () {});
        }
      });
    }
    function renderDonateConfirmSummary(payload) {
      var box = el('donConfirmSummary');
      if (!box) return;
      while (box.firstChild) box.removeChild(box.firstChild);
      var isEn = state.lang === 'en';
      var rows = [
        (isEn ? 'Amount: ' : 'राशि: ') + '₹' + Math.round(Number(payload.amountInr || 0)),
        (isEn ? 'Donor: ' : 'दानदाता: ') + (payload.anonymous ? (isEn ? 'Anonymous Donor' : 'गुप्त दाता') : payload.donorName),
        (isEn ? 'Purpose: ' : 'उद्देश्य: ') + payload.purpose,
        (isEn ? 'Payment Mode: ' : 'भुगतान माध्यम: ') + payload.paymentMode
      ];
      if (payload.donorPhone) rows.push((isEn ? 'Mobile: ' : 'मोबाइल: ') + payload.donorPhone);
      for (var i = 0; i < rows.length; i++) {
        var p = document.createElement('p');
        p.textContent = rows[i];
        box.appendChild(p);
      }
    }

    async function executeConfirmedDonation(payload) {
      if (state.donateSubmitting || !payload) return;
      var dict = I18N[state.lang] || I18N.hi;
      var cfg = state.paymentConfig || {};
      state.donateSubmitting = true;
      try {
        var res = await submitWebDonationToServer(payload.paymentMode, payload, cfg.functionsBaseUrl, null, { lang: state.lang });
        if (!res.ok) {
          var msg = res.code === 'MERCHANT_NOT_CONFIGURED'
            ? (state.lang === 'en'
                ? 'Razorpay merchant keys are not configured on server yet. Please donate via UPI or the Android app.'
                : 'गौशाला Razorpay मर्चेंट कुंजी अभी सर्वर पर कॉन्फ़िगर नहीं है। कृपया UPI या ऐप से दान करें।')
            : (res.message || dict.errGeneralBody);
          setText('donFormError', msg);
          if (el('donFormError')) el('donFormError').classList.remove('hidden');
          return;
        }
        if (payload.paymentMode === 'RAZORPAY' && res.data && res.data.orderId) {
          state.donateActiveOrder = res.data;
          state.donateActivePayload = payload;
          if (el('donGatewayStatusBox')) {
            setText('donGatewayStatusBox', 'Order ID: ' + res.data.orderId + ' (' + (res.data.receiptNumber || '') + ')');
            el('donGatewayStatusBox').classList.remove('hidden');
          }
          state.donatePending = {
            donationId: res.data.donationId,
            receiptNumber: res.data.receiptNumber,
            paymentStatus: 'PENDING_VERIFICATION'
          };
          renderUI();
          var sdkLoaded = await loadExternalScript('https://checkout.razorpay.com/v1/checkout.js');
          if (sdkLoaded && typeof window.Razorpay === 'function') {
            var rzpOptions = buildRazorpayCheckoutOptions({
              orderData: res.data,
              donor: payload,
              purpose: payload.purpose,
              onSuccess: async function (rzpResp) {
                var vRes = await verifyWebRazorpayPayment(
                  {
                    donationId: res.data.donationId,
                    orderId: rzpResp.razorpay_order_id || res.data.orderId,
                    paymentId: rzpResp.razorpay_payment_id || '',
                    signature: rzpResp.razorpay_signature || ''
                  },
                  cfg.functionsBaseUrl,
                  null,
                  { lang: state.lang }
                );
                if (vRes.ok && vRes.data && vRes.data.paymentStatus === 'VERIFIED_SUCCESS') {
                  state.donateActiveOrder = null;
                  state.donatePending = null;
                  state.donateReceipt = {
                    id: res.data.donationId,
                    receiptNumber: vRes.data.receiptNumber || res.data.receiptNumber,
                    dateStr: new Date().toISOString().slice(0, 10),
                    donorName: payload.donorName,
                    anonymous: payload.anonymous,
                    amountInr: payload.amountInr,
                    purpose: payload.purpose,
                    paymentId: rzpResp.razorpay_payment_id || '',
                    orderId: rzpResp.razorpay_order_id || res.data.orderId,
                    paymentStatus: 'VERIFIED_SUCCESS'
                  };
                  renderUI();
                } else {
                  setText('donFormError', vRes.message || dict.errGeneralBody);
                  if (el('donFormError')) el('donFormError').classList.remove('hidden');
                }
              },
              onDismiss: function () {
                renderUI();
              }
            });
            var rzp = new window.Razorpay(rzpOptions);
            rzp.on('payment.failed', async function (failEvt) {
              var errObj = (failEvt && failEvt.error) || {};
              var reason = [errObj.code || 'PAYMENT_FAILED', errObj.description || errObj.reason || 'Payment failed'].join(': ');
              await verifyWebRazorpayPayment(
                {
                  donationId: res.data.donationId,
                  orderId: res.data.orderId,
                  paymentFailed: true,
                  failureReason: reason
                },
                cfg.functionsBaseUrl,
                null,
                { lang: state.lang }
              );
              state.donateActiveOrder = null;
              state.donatePending = null;
              setText('donFormError', reason);
              if (el('donFormError')) el('donFormError').classList.remove('hidden');
              renderUI();
            });
            rzp.open();
          } else if (!res.data.dynamicQrEnabled) {
            if (res.data.checkoutUrl && /^https:\/\//i.test(res.data.checkoutUrl)) {
              setText(
                'donFormError',
                state.lang === 'en'
                  ? 'Order created (' + res.data.orderId + '). Checkout popup was blocked; check status below after payment.'
                  : 'ऑर्डर बन गया (' + res.data.orderId + ')। चेकआउट विंडो लोड नहीं हो सकी; भुगतान के बाद नीचे स्थिति जाँचें।'
              );
            } else {
              setText(
                'donFormError',
                state.lang === 'en'
                  ? 'Razorpay checkout script could not load right now. Please check connection or retry.'
                  : 'Razorpay चेकआउट स्क्रिप्ट अभी लोड नहीं हो सकी। कृपया नेटवर्क जाँचकर पुनः प्रयास करें।'
              );
            }
            if (el('donFormError')) el('donFormError').classList.remove('hidden');
          }
        } else {
          state.donateActiveOrder = null;
          state.donatePending = {
            donationId: (res.data && res.data.donationId) || '',
            receiptNumber: (res.data && res.data.receiptNumber) || '',
            paymentStatus: 'PENDING_VERIFICATION'
          };
          state.donateClientNonce = 'JBGS' + Date.now().toString(36).toUpperCase().slice(-8);
          if (el('donUtrInput')) el('donUtrInput').value = '';
        }
        renderUI();
      } finally {
        state.donateSubmitting = false;
      }
    }

    if (el('donConfirmBackBtn')) {
      el('donConfirmBackBtn').addEventListener('click', function () {
        state.donatePendingConfirmPayload = null;
        if (el('donConfirmModal')) el('donConfirmModal').classList.add('hidden');
      });
    }
    if (el('donConfirmProceedBtn')) {
      el('donConfirmProceedBtn').addEventListener('click', async function () {
        var pendingPayload = state.donatePendingConfirmPayload;
        state.donatePendingConfirmPayload = null;
        if (el('donConfirmModal')) el('donConfirmModal').classList.add('hidden');
        await executeConfirmedDonation(pendingPayload);
      });
    }
    if (el('donCheckStatusBtn')) {
      el('donCheckStatusBtn').addEventListener('click', async function () {
        var ord = state.donateActiveOrder;
        if (!ord || !ord.donationId || state.donateSubmitting) return;
        state.donateSubmitting = true;
        try {
          var cfg = state.paymentConfig || {};
          var stRes = await checkWebDonationStatus(ord.donationId, cfg.functionsBaseUrl, null, { lang: state.lang });
          if (stRes.ok && stRes.data && stRes.data.paymentStatus === 'VERIFIED_SUCCESS') {
            var p = state.donateActivePayload || {};
            state.donateActiveOrder = null;
            state.donatePending = null;
            state.donateReceipt = {
              id: ord.donationId,
              receiptNumber: stRes.data.receiptNumber || ord.receiptNumber,
              dateStr: new Date().toISOString().slice(0, 10),
              donorName: p.donorName || '',
              anonymous: Boolean(p.anonymous),
              amountInr: p.amountInr || 0,
              purpose: p.purpose || 'GAU_SEVA',
              paymentId: stRes.data.paymentId || '',
              orderId: stRes.data.orderId || ord.orderId,
              paymentStatus: 'VERIFIED_SUCCESS'
            };
            renderUI();
          } else {
            if (state.donatePending && stRes.data && stRes.data.paymentStatus) {
              state.donatePending.paymentStatus = stRes.data.paymentStatus;
            }
            setText('donFormError', stRes.message || (I18N[state.lang] || I18N.hi).donPendingBody);
            if (el('donFormError')) el('donFormError').classList.remove('hidden');
            renderUI();
          }
        } finally {
          state.donateSubmitting = false;
        }
      });
    }
    if (el('donCancelOrderBtn')) {
      el('donCancelOrderBtn').addEventListener('click', async function () {
        var ord = state.donateActiveOrder;
        if (!ord || !ord.donationId || state.donateSubmitting) return;
        var dict = I18N[state.lang] || I18N.hi;
        state.donateSubmitting = true;
        try {
          var cfg = state.paymentConfig || {};
          await verifyWebRazorpayPayment(
            {
              donationId: ord.donationId,
              orderId: ord.orderId,
              paymentCancelled: true,
              failureReason: dict.donCancelledMsg
            },
            cfg.functionsBaseUrl,
            null,
            { lang: state.lang }
          );
          state.donateActiveOrder = null;
          state.donatePending = {
            donationId: ord.donationId,
            receiptNumber: ord.receiptNumber,
            paymentStatus: 'CANCELLED'
          };
          setText('donFormError', dict.donCancelledMsg);
          if (el('donFormError')) el('donFormError').classList.remove('hidden');
          renderUI();
        } finally {
          state.donateSubmitting = false;
        }
      });
    }

    if (el('webDonationForm')) {
      el('webDonationForm').addEventListener('submit', function (evt) {
        evt.preventDefault();
        if (state.donateSubmitting) return;
        var dict = I18N[state.lang] || I18N.hi;
        var cfg = state.paymentConfig || {};
        if (cfg.paymentsEnabled === false) {
          setText('donFormError', dict.donPaymentsPaused);
          el('donFormError').classList.remove('hidden');
          return;
        }
        if (state.donateMode === 'UPI' && !hasWebOfficialUpiOrQr(cfg)) {
          setText('donFormError', dict.donUpiNoticeMissing);
          el('donFormError').classList.remove('hidden');
          return;
        }
        var isAnon = Boolean(el('donAnonymousCheckbox') && el('donAnonymousCheckbox').checked);
        var rawDonorName = (el('donNameInput') && el('donNameInput').value) || '';
        var payload = {
          amountInr: Number((el('donAmountInput') && el('donAmountInput').value) || 0),
          anonymous: isAnon,
          donorName: isAnon ? 'गुप्त दाता / Anonymous Donor' : (rawDonorName.trim() || (state.lang === 'en' ? 'Donor' : 'गौसेवक')),
          donorPhone: (el('donPhoneInput') && el('donPhoneInput').value) || '',
          donorEmail: (el('donEmailInput') && el('donEmailInput').value) || '',
          donorCity: (el('donCityInput') && el('donCityInput').value) || '',
          purpose: (el('donPurposeSelect') && el('donPurposeSelect').value) || 'GAU_SEVA',
          paymentMode: state.donateMode,
          paymentProviderRef: (el('donUtrInput') && el('donUtrInput').value) || '',
          requestDynamicQr: state.donateMode === 'RAZORPAY',
          idempotencyKey: 'web_' + Date.now() + '_' + Math.random().toString(36).slice(2, 8)
        };
        var valErr = validateWebDonationForm(
          {
            amountInr: payload.amountInr,
            anonymous: isAnon,
            donorName: rawDonorName,
            donorPhone: payload.donorPhone,
            donorEmail: payload.donorEmail,
            paymentMode: payload.paymentMode,
            paymentProviderRef: payload.paymentProviderRef
          },
          state.lang,
          { requireDonorName: false }
        );
        if (valErr) {
          setText('donFormError', valErr);
          el('donFormError').classList.remove('hidden');
          return;
        }
        if (state.donateMode === 'RAZORPAY' && !isWebRazorpayConfigured(cfg)) {
          setText(
            'donFormError',
            state.lang === 'en'
              ? 'Payment Gateway is disabled until merchant credentials are configured.'
              : 'पेमेंट गेटवे मर्चेंट Credentials सेट होने तक सुरक्षित रूप से बंद है।'
          );
          el('donFormError').classList.remove('hidden');
          return;
        }
        el('donFormError').classList.add('hidden');
        if (el('donConfirmModal')) {
          state.donatePendingConfirmPayload = payload;
          renderDonateConfirmSummary(payload);
          el('donConfirmModal').classList.remove('hidden');
        } else {
          executeConfirmedDonation(payload);
        }
      });
    }

    // Delete Account page event listeners
    if (el('delGoogleSignInBtn')) {
      el('delGoogleSignInBtn').addEventListener('click', async function () {
        if (!webAuthState.initialized || typeof webAuthState.signInWithPopupFn !== 'function') {
          state.deleteError = state.lang === 'en'
            ? 'Google Sign-In SDK is still loading or unavailable.'
            : 'Google साइन-इन SDK अभी लोड हो रहा है या उपलब्ध नहीं है।';
          renderUI();
          return;
        }
        try {
          state.deleteError = '';
          var res = await webAuthState.signInWithPopupFn(webAuthState.authInstance, webAuthState.googleProvider);
          webAuthState.user = (res && res.user) || (webAuthState.authInstance && webAuthState.authInstance.currentUser) || null;
          state.deleteOutcome = null;
          state.deleteReauthVerified = false;
          if (webAuthState.user) {
            state.deleteAdminBlocked = await checkWebUserIsAdmin(webAuthState.user);
          }
          renderUI();
        } catch (err) {
          state.deleteError = (err && err.message) || 'Google sign-in failed';
          renderUI();
        }
      });
    }

    if (el('delEmailAuthForm')) {
      el('delEmailAuthForm').addEventListener('submit', async function (evt) {
        evt.preventDefault();
        var emailInput = el('delEmailInput');
        var passwordInput = el('delPasswordInput');
        var email = emailInput ? emailInput.value.trim() : '';
        var password = passwordInput ? passwordInput.value : '';
        if (!email || !password) {
          state.deleteError = state.lang === 'en'
            ? 'Please enter both email and password.'
            : 'कृपया ईमेल और पासवर्ड दोनों दर्ज करें।';
          renderUI();
          return;
        }
        if (!webAuthState.initialized || typeof webAuthState.signInWithEmailAndPasswordFn !== 'function') {
          state.deleteError = state.lang === 'en'
            ? 'Email Authentication SDK is still loading or unavailable.'
            : 'ईमेल प्रमाणीकरण सेवा अभी लोड हो रही है या उपलब्ध नहीं है।';
          renderUI();
          return;
        }
        try {
          state.deleteError = '';
          var res = await webAuthState.signInWithEmailAndPasswordFn(webAuthState.authInstance, email, password);
          webAuthState.user = (res && res.user) || (webAuthState.authInstance && webAuthState.authInstance.currentUser) || null;
          state.deleteOutcome = null;
          state.deleteReauthVerified = false;
          if (passwordInput) passwordInput.value = '';
          if (webAuthState.user) {
            state.deleteAdminBlocked = await checkWebUserIsAdmin(webAuthState.user);
          }
          renderUI();
        } catch (err) {
          state.deleteError = (err && err.message) || 'Email sign-in failed';
          renderUI();
        }
      });
    }

    if (el('delSignOutBtn')) {
      el('delSignOutBtn').addEventListener('click', async function () {
        if (webAuthState.initialized && typeof webAuthState.signOutFn === 'function') {
          try {
            await webAuthState.signOutFn(webAuthState.authInstance);
          } catch (_) {}
        }
        webAuthState.user = null;
        state.deleteAdminBlocked = false;
        state.deleteReauthVerified = false;
        state.deleteOutcome = null;
        state.deleteError = '';
        renderUI();
      });
    }

    if (el('delReauthPasswordBtn')) {
      el('delReauthPasswordBtn').addEventListener('click', async function () {
        var user = webAuthState.user || (webAuthState.authInstance && webAuthState.authInstance.currentUser);
        if (!user) return;
        var pwdInput = el('delReauthPasswordInput');
        var password = pwdInput ? pwdInput.value : '';
        if (!password) {
          state.deleteError = state.lang === 'en'
            ? 'Please enter your current password.'
            : 'कृपया अपना वर्तमान पासवर्ड दर्ज करें।';
          renderUI();
          return;
        }
        if (!webAuthState.emailAuthProvider || typeof webAuthState.reauthenticateWithCredentialFn !== 'function') {
          state.deleteError = state.lang === 'en'
            ? 'Re-authentication service unavailable.'
            : 'पुनः सत्यापन सेवा अभी उपलब्ध नहीं है।';
          renderUI();
          return;
        }
        try {
          state.deleteError = '';
          var cred = webAuthState.emailAuthProvider.credential(user.email, password);
          await webAuthState.reauthenticateWithCredentialFn(user, cred);
          if (typeof user.getIdToken === 'function') {
            await user.getIdToken(true);
          }
          state.deleteReauthVerified = true;
          if (pwdInput) pwdInput.value = '';
          renderUI();
        } catch (err) {
          state.deleteError = (err && err.message) || 'Password re-authentication failed';
          renderUI();
        }
      });
    }

    if (el('delReauthGoogleBtn')) {
      el('delReauthGoogleBtn').addEventListener('click', async function () {
        var user = webAuthState.user || (webAuthState.authInstance && webAuthState.authInstance.currentUser);
        if (!user) return;
        if (!webAuthState.googleProvider || typeof webAuthState.reauthenticateWithPopupFn !== 'function') {
          state.deleteError = state.lang === 'en'
            ? 'Google re-authentication service unavailable.'
            : 'Google पुनः सत्यापन सेवा अभी उपलब्ध नहीं है।';
          renderUI();
          return;
        }
        try {
          state.deleteError = '';
          await webAuthState.reauthenticateWithPopupFn(user, webAuthState.googleProvider);
          if (typeof user.getIdToken === 'function') {
            await user.getIdToken(true);
          }
          state.deleteReauthVerified = true;
          renderUI();
        } catch (err) {
          state.deleteError = (err && err.message) || 'Google re-authentication failed';
          renderUI();
        }
      });
    }

    if (el('delConfirmCheckbox')) {
      el('delConfirmCheckbox').addEventListener('change', function () {
        if (el('delExecuteBtn')) {
          el('delExecuteBtn').disabled = !el('delConfirmCheckbox').checked || state.deleteSubmitting;
        }
      });
    }

    async function executeAccountDeletionWeb() {
      if (state.deleteSubmitting) return;
      state.deleteSubmitting = true;
      state.deleteError = '';
      renderUI();
      try {
        var res = await callDeleteUserAccountEndpoint(DEFAULT_FUNCTIONS_BASE_URL, null, {
          lang: state.lang
        });
        state.deleteSubmitting = false;
        if (res.outcomeKind === 'reauth_required') {
          state.deleteReauthVerified = false;
          state.deleteError = res.message;
          renderUI();
          return;
        }
        if (res.outcomeKind === 'admin_deferred') {
          state.deleteAdminBlocked = true;
          state.deleteOutcome = res;
          renderUI();
          return;
        }
        state.deleteOutcome = res;
        if (res.shouldSignOut) {
          if (webAuthState.initialized && typeof webAuthState.signOutFn === 'function') {
            try {
              await webAuthState.signOutFn(webAuthState.authInstance);
            } catch (_) {}
          }
          webAuthState.user = null;
        }
        renderUI();
      } catch (err) {
        state.deleteSubmitting = false;
        state.deleteOutcome = {
          ok: false,
          status: 0,
          code: 'NETWORK_ERROR',
          outcomeKind: 'network_error',
          shouldSignOut: false,
          jobId: '',
          message: (err && err.message) || 'Network error'
        };
        renderUI();
      }
    }

    if (el('delExecuteBtn')) {
      el('delExecuteBtn').addEventListener('click', executeAccountDeletionWeb);
    }
    if (el('delRetryBtn')) {
      el('delRetryBtn').addEventListener('click', executeAccountDeletionWeb);
    }
    if (el('delResetFlowBtn')) {
      el('delResetFlowBtn').addEventListener('click', function () {
        state.deleteOutcome = null;
        state.deleteReauthVerified = false;
        state.deleteError = '';
        renderUI();
      });
    }
    if (el('delOutcomeHomeBtn')) {
      el('delOutcomeHomeBtn').addEventListener('click', function (evt) {
        evt.preventDefault();
        navigateTo('/');
      });
    }

    el('retryBtn').addEventListener('click', function () {
      if (state.routeView === 'cattle' && (state.cattleId || state.animalCode)) {
        fetchCattleCard(state.cattleId || state.animalCode, state.animalCode);
      } else {
        handleRouteChange();
      }
    });
    el('offlineRetryBtn').addEventListener('click', function () {
      if (state.routeView === 'cattle' && (state.cattleId || state.animalCode)) {
        fetchCattleCard(state.cattleId || state.animalCode, state.animalCode);
      } else {
        updateOfflineBanner();
      }
    });

    var photoFrame = el('cowPhotoFrame');
    if (photoFrame) {
      photoFrame.addEventListener('click', openPhotoLightbox);
      photoFrame.addEventListener('keydown', function (evt) {
        if (evt.key === 'Enter' || evt.key === ' ') {
          evt.preventDefault();
          openPhotoLightbox();
        }
      });
    }

    var lightboxCloseBtn = el('lightboxCloseBtn');
    if (lightboxCloseBtn) {
      lightboxCloseBtn.addEventListener('click', closePhotoLightbox);
    }
    var lightbox = el('photoLightbox');
    if (lightbox) {
      lightbox.addEventListener('click', function (evt) {
        if (evt.target === lightbox) closePhotoLightbox();
      });
    }
    window.addEventListener('keydown', function (evt) {
      if (evt.key === 'Escape') closePhotoLightbox();
    });

    el('printBtn').addEventListener('click', function () {
      window.print();
    });
    el('pdfBtn').addEventListener('click', function () {
      window.print();
    });

    window.addEventListener('popstate', handleRouteChange);
    window.addEventListener('online', function () {
      updateOfflineBanner();
      if (state.routeView === 'cattle' && state.errorKind === 'offline' && (state.cattleId || state.animalCode)) {
        fetchCattleCard(state.cattleId || state.animalCode, state.animalCode);
      } else if (state.routeView === 'donate') {
        fetchPublicPaymentConfigFromFirestore().then(function (cfg) {
          state.paymentConfig = cfg;
          if (state.routeView === 'donate') renderUI();
        });
      }
    });
    window.addEventListener('offline', updateOfflineBanner);
    window.addEventListener('focus', function () {
      if (state.routeView === 'donate') {
        fetchPublicPaymentConfigFromFirestore().then(function (cfg) {
          state.paymentConfig = cfg;
          if (state.routeView === 'donate') renderUI();
        });
      }
    });
    if (typeof document !== 'undefined' && typeof document.addEventListener === 'function') {
      document.addEventListener('visibilitychange', function () {
        if (!document.hidden && state.routeView === 'donate') {
          fetchPublicPaymentConfigFromFirestore().then(function (cfg) {
            state.paymentConfig = cfg;
            if (state.routeView === 'donate') renderUI();
          });
        }
      });
    }
  }

  var loadedScriptCache = {};
  function loadExternalScript(src) {
    if (typeof document === 'undefined') return Promise.resolve(false);
    if (loadedScriptCache[src]) return loadedScriptCache[src];
    loadedScriptCache[src] = new Promise(function (resolve) {
      var script = document.createElement('script');
      script.src = src;
      script.async = true;
      script.onload = function () { resolve(true); };
      script.onerror = function () { resolve(false); };
      document.head.appendChild(script);
    });
    return loadedScriptCache[src];
  }

  async function bootstrapHostedFirebaseSdks() {
    if (typeof window === 'undefined' || !window.location) return;
    if (!window.firebase) {
      var okApp = await loadExternalScript('/__/firebase/10.12.5/firebase-app-compat.js');
      if (!okApp) return;
      await loadExternalScript('/__/firebase/10.12.5/firebase-auth-compat.js');
      await loadExternalScript('/__/firebase/10.12.5/firebase-app-check-compat.js');
      await loadExternalScript('/__/firebase/init.js');
    }
    var fb = window.firebase;
    if (!fb || !fb.apps || !fb.apps.length) return;
    if (typeof fb.auth === 'function') {
      var auth = fb.auth();
      var googleProvider = fb.auth.GoogleAuthProvider ? new fb.auth.GoogleAuthProvider() : null;
      var emailAuthProvider = fb.auth.EmailAuthProvider || null;
      initWebAuth({
        auth: auth,
        googleProvider: googleProvider,
        emailAuthProvider: emailAuthProvider,
        signInWithPopup: function (a, p) { return a.signInWithPopup(p); },
        signInWithEmailAndPassword: function (a, e, p) { return a.signInWithEmailAndPassword(e, p); },
        reauthenticateWithPopup: function (u, p) { return u.reauthenticateWithPopup(p); },
        reauthenticateWithCredential: function (u, c) { return u.reauthenticateWithCredential(c); },
        signOut: function (a) { return a.signOut(); }
      });
      if (typeof auth.onAuthStateChanged === 'function') {
        auth.onAuthStateChanged(function (user) {
          webAuthState.user = user || null;
          if (user) {
            checkWebUserIsAdmin(user).then(function (isAdmin) {
              state.deleteAdminBlocked = Boolean(isAdmin);
              renderUI();
            });
          } else {
            state.deleteAdminBlocked = false;
          }
          renderUI();
        });
      }
    }
    var siteKey = resolveWebRecaptchaSiteKey();
    if (siteKey && typeof fb.appCheck === 'function') {
      try {
        var ac = fb.appCheck();
        ac.activate(siteKey, true);
        webAppCheckState.initialized = true;
        webAppCheckState.provider = 'recaptcha-enterprise';
        webAppCheckState.instance = ac;
        webAppCheckState.getTokenFn = function (forceRefresh) {
          return ac.getToken(Boolean(forceRefresh));
        };
        webAppCheckState.lastError = null;
      } catch (err) {
        webAppCheckState.lastError = (err && err.message) || 'app_check_init_failed';
      }
    }
    if (state.routeView === 'donate') {
      fetchPublicPaymentConfigFromFirestore().then(function (cfg) {
        state.paymentConfig = cfg;
        if (state.routeView === 'donate') renderUI();
      });
    }
    renderUI();
  }

  if (typeof document !== 'undefined') {
    document.addEventListener('DOMContentLoaded', function () {
      bindEvents();
      handleRouteChange();
      bootstrapHostedFirebaseSdks();
    });
  }
})(typeof window !== 'undefined' ? window : globalThis);
