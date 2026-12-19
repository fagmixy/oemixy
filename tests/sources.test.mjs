import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';
import { encryptBufferAesGcm, decryptBufferAesGcm } from '../scripts/encrypt_release_assets.mjs';

function loadSourceModule(relPath, customHttp) {
  const code = fs.readFileSync(relPath, 'utf8');
  const windowObj = {
    OEMixySources: {},
    OEMixyHttp: customHttp || {
      get: async () => ({ ok: false, status: 0, body: '' }),
      post: async () => ({ ok: false, status: 0, body: '' }),
      request: async () => ({ ok: false, status: 0, body: '' })
    }
  };
  const context = {
    window: windowObj,
    DOMParser: class {
      parseFromString() {
        return { querySelectorAll: () => [], querySelector: () => null };
      }
    },
    URL,
    atob: (b64) => Buffer.from(b64, 'base64').toString('utf8'),
    crypto: globalThis.crypto,
    TextEncoder,
    TextDecoder,
    console
  };
  vm.runInNewContext(code, context);
  return windowObj.OEMixySources;
}

test('All core and upgraded sources register cleanly with OEMixySources and complete sections', () => {
  const akwam = loadSourceModule('app/src/main/assets/sources/akwam.js').akwam;
  const oldakwam = loadSourceModule('app/src/main/assets/sources/oldakwam.js').oldakwam;
  const fasel = loadSourceModule('app/src/main/assets/sources/faselhd.js').faselhd;
  const arabseed = loadSourceModule('app/src/main/assets/sources/arabseed.js').arabseed;
  const aflamfree = loadSourceModule('app/src/main/assets/sources/aflamfree.js').aflamfree;
  const topcinema = loadSourceModule('app/src/main/assets/sources/topcinema.js').topcinema;
  const tuktuk = loadSourceModule('app/src/main/assets/sources/tuktukcinema.js').tuktukcinema;
  const egydead = loadSourceModule('app/src/main/assets/sources/egydead.js').egydead;
  const cimanow = loadSourceModule('app/src/main/assets/sources/cimanow.js').cimanow;
  const showbox = loadSourceModule('app/src/main/assets/sources/showbox.js').showbox;
  const telebox = loadSourceModule('app/src/main/assets/sources/telebox.js').telebox;
  const themoviebox = loadSourceModule('app/src/main/assets/sources/themoviebox.js').themoviebox;
  const wecima = loadSourceModule('app/src/main/assets/sources/wecima.js').wecima;
  const movizland = loadSourceModule('app/src/main/assets/sources/movizland.js').movizland;
  const cinamana = loadSourceModule('app/src/main/assets/sources/cinamana.js').cinamana;
  const fivetv = loadSourceModule('app/src/main/assets/sources/fivetv.js').fivetv;

  assert.equal(akwam.name, 'أكوام • Akwam');
  assert.equal(oldakwam.name, 'أكوام القديم • Old Akwam');
  assert.equal(fasel.name, 'فاصل إعلاني • FaselHD');
  assert.equal(arabseed.name, 'عرب سيد • ArabSeed');
  assert.equal(aflamfree.name, 'أفلام فري • AflamFree');
  assert.equal(topcinema.name, 'توب سينما • TopCinema');
  assert.equal(tuktuk.name, 'توك توك سينما • TukTukCinema');
  assert.equal(telebox.name, 'تيلي بوكس • TeleBox');
  assert.ok(egydead && typeof egydead.getDetails === 'function');
  assert.ok(cimanow && typeof cimanow.getDetails === 'function');
  assert.ok(showbox && typeof showbox.getStreams === 'function');
  assert.ok(themoviebox && typeof themoviebox.getStreams === 'function');
  assert.ok(wecima && typeof wecima.getItems === 'function');
  assert.ok(movizland && typeof movizland.getStreams === 'function');
  assert.ok(cinamana && typeof cinamana.getItems === 'function');
  assert.ok(fivetv && typeof fivetv.getItems === 'function');
});

test('index.html and manifest.json enforce OEMixy branding, 6-button topbar, 4-tab settings, phone layout, sources manager, and update alerts', () => {
  const html = fs.readFileSync('app/src/main/assets/index.html', 'utf8');
  const manifest = JSON.parse(fs.readFileSync('manifest.json', 'utf8'));

  assert.equal(manifest.app, 'OEMixy');
  assert.ok(Number.isInteger(manifest.version) && manifest.version >= 11);
  assert.ok(Number.isInteger(manifest.sourcesVersion) && manifest.sourcesVersion >= 11);
  assert.ok(manifest.files.includes('index.html'));
  assert.ok(manifest.files.includes('oemixy-mark.png'));
  assert.ok(manifest.files.includes('sources/oldakwam.js'));
  assert.ok(manifest.files.includes('sources/telebox.js'));

  assert.equal(/streamixy/i.test(html), false);

  // Ordered 6-button topbar controls (theme consolidated into Settings)
  assert.equal(html.includes('id="btnThemeTop"'), false);
  const idxHome = html.indexOf('id="btnHomeTop"');
  const idxSearch = html.indexOf('id="btnSearchTop"');
  const idxFav = html.indexOf('id="btnFavTop"');
  const idxSources = html.indexOf('id="btnSourcesTop"');
  const idxUpdates = html.indexOf('id="btnUpdatesTop"');
  const idxSettings = html.indexOf('id="btnSettingsTop"');

  assert.ok(idxHome > 0 && idxHome < idxSearch);
  assert.ok(idxSearch < idxFav);
  assert.ok(idxFav < idxSources);
  assert.ok(idxSources < idxUpdates);
  assert.ok(idxUpdates < idxSettings);

  // 4-tab Settings modal + Phone layout + Sources manager + Domain editor + Sub controls + TeleBox
  assert.ok(html.includes('id="tabBtnAppearance"'));
  assert.ok(html.includes('id="tabBtnPlayer"'));
  assert.ok(html.includes('id="tabBtnSubtitles"'));
  assert.ok(html.includes('id="tabBtnLanguage"'));
  assert.ok(html.includes('sources/oldakwam.js'));
  assert.ok(html.includes('sources/telebox.js'));
  assert.ok(html.includes('id="sourceConfigOverlay"'));
  assert.ok(html.includes('subBgOpacitySlider'));
  assert.ok(html.includes('subPosSlider'));
  assert.ok(html.includes('subEnabled:on'));
  assert.ok(html.includes('renderSourceLogoHtml'));
  assert.ok(html.includes('data-style-opt="layout:phone"'));
  assert.ok(html.includes('id="sourcesOverlay"'));
  assert.ok(html.includes('id="settingsOverlay"'));
  assert.ok(html.includes('data-lang-opt="ar"'));
  assert.ok(html.includes('data-lang-opt="fr"'));
  assert.ok(html.includes('data-lang-opt="en"'));
  assert.ok(html.includes('window.onUpdateAvailable'));
  assert.ok(html.includes('window.onNoUpdateAvailable'));
  assert.ok(html.includes('أنت تملك آخر تحديث'));

  // Horizontal rail panel removed
  assert.equal(html.includes('rail-panel'), false);
});

test('Release asset encryption, OE_KEY configuration, and R8/ProGuard keep rules are properly wired', () => {
  const sample = Buffer.from('<html><body>OEMixy Secret UI</body></html>', 'utf8');
  const testKey = 'my-fixed-oe-secret-key';
  const encrypted = encryptBufferAesGcm(sample, testKey);
  assert.equal(encrypted.subarray(0, 8).toString('ascii'), 'OEMXENC1');
  assert.equal(encrypted.includes('OEMixy Secret UI'), false);
  const decrypted = decryptBufferAesGcm(encrypted, testKey);
  assert.equal(decrypted.toString('utf8'), sample.toString('utf8'));

  const proguard = fs.readFileSync('app/proguard-rules.pro', 'utf8');
  assert.ok(proguard.includes('@android.webkit.JavascriptInterface'));
  assert.ok(proguard.includes('com.oemixy.app.MainActivity$TvBridge'));

  const gradle = fs.readFileSync('app/build.gradle.kts', 'utf8');
  assert.ok(gradle.includes('isMinifyEnabled = true'));
  assert.ok(gradle.includes('isShrinkResources = true'));
  assert.ok(
    gradle.includes('providers.environmentVariable("OE_KEY")') || gradle.includes('System.getenv("OE_KEY")')
  );
  assert.ok(gradle.includes('hasEncryptedIndexAsset'));
  assert.ok(gradle.includes('"fagmixy/oemixy"'));

  const workflow = fs.readFileSync('.github/workflows/build-apk.yml', 'utf8');
  const activeWorkflowLines = workflow
    .split('\n')
    .filter((l) => !l.trim().startsWith('#'))
    .join('\n');
  assert.equal(activeWorkflowLines.includes('node scripts/encrypt_release_assets.mjs'), false);
  assert.ok(activeWorkflowLines.includes('fagmixy/oemixy'));

  const updateKt = fs.readFileSync('app/src/main/java/com/oemixy/app/UpdateManager.kt', 'utf8');
  assert.ok(updateKt.includes('"fagmixy/oemixy"'));
  assert.ok(updateKt.includes('https://raw.githubusercontent.com/$UPDATE_REPO/$UPDATE_BRANCH'));
  assert.ok(updateKt.includes('https://api.github.com/repos/$UPDATE_REPO/releases/latest'));
  assert.equal(updateKt.includes('AssetVault.encryptIfConfigured'), false);

  const mainKt = fs.readFileSync('app/src/main/java/com/oemixy/app/MainActivity.kt', 'utf8');
  assert.equal(mainKt.includes('private const val FEBBOX_UI_TOKEN'), false);
  assert.ok(mainKt.includes('AssetVault.getFebboxToken()'));
  assert.ok(mainKt.includes('fun getDefaultSourceToken'));
  assert.ok(mainKt.includes('reqUrl.contains("/logos/")'));
});

test('All 11 local source logos are bundled, listed in manifest.json, and wired in index.html', () => {
  const html = fs.readFileSync('app/src/main/assets/index.html', 'utf8');
  const manifest = JSON.parse(fs.readFileSync('manifest.json', 'utf8'));
  const expectedLogos = [
    'tuktukcinema',
    'cinamana',
    'cimanow',
    'akwam',
    'themoviebox',
    'anime4up',
    'telebox',
    'cimalina',
    'aflamfree',
    'oldakwam',
    'aflamtop'
  ];

  assert.ok(html.includes('LOCAL_SOURCE_LOGOS'));
  for (const id of expectedLogos) {
    assert.ok(fs.existsSync(`app/src/main/assets/logos/${id}.jpg`), `Missing logo file for ${id}`);
    assert.ok(fs.statSync(`app/src/main/assets/logos/${id}.jpg`).size > 1024, `Empty logo file for ${id}`);
    assert.ok(manifest.files.includes(`logos/${id}.jpg`), `Missing manifest entry for ${id}`);
    assert.ok(html.includes(`"${id}"`), `Missing LOCAL_SOURCE_LOGOS entry for ${id}`);
  }
});

test('Subtitles, Old Akwam, and 5TV fixes are wired cleanly', () => {
  const playerKt = fs.readFileSync('app/src/main/java/com/oemixy/app/PlayerActivity.kt', 'utf8');
  assert.ok(playerKt.includes('DefaultDataSource.Factory(this, okHttpFactory)'));
  assert.ok(playerKt.includes('SubtitleManager.parseCueFile'));
  assert.ok(playerKt.includes('SubtitleManager.lookupCuesAt'));

  const subMgrKt = fs.readFileSync('app/src/main/java/com/oemixy/app/SubtitleManager.kt', 'utf8');
  assert.ok(subMgrKt.includes('fun parseCueFile'));
  assert.ok(subMgrKt.includes('fun lookupCuesAt'));

  const oldAkwamJs = fs.readFileSync('app/src/main/assets/sources/oldakwam.js', 'utf8');
  assert.ok(oldAkwamJs.includes('/cat/156/'));
  assert.ok(oldAkwamJs.includes('/search/${q}'));
  assert.ok(oldAkwamJs.includes('.sub_episode_links'));
  assert.ok(oldAkwamJs.includes('json?.direct_link'));

  const fiveTvJs = fs.readFileSync('app/src/main/assets/sources/fivetv.js', 'utf8');
  assert.ok(fiveTvJs.includes('ftv_71_access_url'));
  assert.ok(fiveTvJs.includes('data-page'));
});

test('Encrypted index.html and all 25 sources/*.js decrypt cleanly and register all sources', () => {
  const key = 'ci-test-oe-key';
  const htmlPlain = fs.readFileSync('app/src/main/assets/index.html');
  const htmlEnc = encryptBufferAesGcm(htmlPlain, key);
  const htmlDec = decryptBufferAesGcm(htmlEnc, key).toString('utf8');

  const inlineScripts = [...htmlDec.matchAll(/<script>([\s\S]*?)<\/script>/g)].map((m) => m[1]);
  assert.equal(inlineScripts.length, 2);
  for (const code of inlineScripts) {
    new vm.Script(code);
  }

  const srcFiles = fs.readdirSync('app/src/main/assets/sources').filter((f) => f.endsWith('.js'));
  assert.equal(srcFiles.length, 25);

  const windowObj = {
    OEMixySources: {},
    OEMixyUtils: {
      getSourceToken: () => '',
      resolveSourceHosts: (_id, defaults) => defaults,
      absUrl: (p, b) => new URL(p, b).href
    },
    OEMixyHttp: {
      request: async () => ({ ok: false, status: 0, body: '' }),
      post: async () => ({ ok: false, status: 0, body: '' })
    }
  };
  const ctx = {
    window: windowObj,
    DOMParser: class { parseFromString() { return { querySelectorAll: () => [], querySelector: () => null }; } },
    URL,
    atob: (b) => Buffer.from(b, 'base64').toString('utf8'),
    crypto: globalThis.crypto,
    TextEncoder,
    TextDecoder,
    console
  };

  for (const file of srcFiles) {
    const plain = fs.readFileSync(`app/src/main/assets/sources/${file}`);
    const enc = encryptBufferAesGcm(plain, key);
    const dec = decryptBufferAesGcm(enc, key).toString('utf8');
    vm.runInNewContext(dec, ctx, { filename: file });
  }
  assert.equal(Object.keys(windowObj.OEMixySources).length, 25);

  const mainKt = fs.readFileSync('app/src/main/java/com/oemixy/app/MainActivity.kt', 'utf8');
  assert.equal(mainKt.includes('loadDataWithBaseURL'), false);
  assert.ok(mainKt.includes('loadUrl("file:///android_asset/index.html'));
  assert.ok(mainKt.includes('/oemixy_ota/index.html'));
});

test('Upgraded subtitles, player quality, TV Grid, 3D mode, story zoom, and D-Pad focus rules are wired across Kotlin and UI', () => {
  const html = fs.readFileSync('app/src/main/assets/index.html', 'utf8');
  const mainKt = fs.readFileSync('app/src/main/java/com/oemixy/app/MainActivity.kt', 'utf8');
  const playerKt = fs.readFileSync('app/src/main/java/com/oemixy/app/PlayerActivity.kt', 'utf8');
  const subMgrKt = fs.readFileSync('app/src/main/java/com/oemixy/app/SubtitleManager.kt', 'utf8');
  const overlayKt = fs.readFileSync('app/src/main/java/com/oemixy/app/CustomSubtitleOverlayView.kt', 'utf8');

  // Yellow-outline focus only (no opaque gradient yellow focus fills)
  assert.equal(html.includes('linear-gradient(135deg, #f8c654, #e49c1a)'), false);
  assert.ok(html.includes('data-style-opt="layout:grid"'));
  assert.ok(html.includes('id="gridStage"'));
  assert.ok(html.includes('id="subSizeSlider"'));
  assert.ok(html.includes('id="subContourSlider"'));
  assert.ok(html.includes('confirmSubProviders'));
  assert.ok(html.includes('prov-status-badge'));
  assert.ok(html.includes('btnStoryFontInc'));
  assert.ok(html.includes('btnStoryFontDec'));
  assert.ok(html.includes('btnStoryFontReset'));
  assert.ok(html.includes('applyUi3d'));
  assert.ok(html.includes('moveGeometricFocus'));
  assert.ok(html.includes('savePreModalFocus'));
  assert.ok(html.includes('normalizeSearchText'));

  // MainActivity bridge & transparent window flags
  assert.ok(mainKt.includes('fun setUi3dMode'));
  assert.ok(mainKt.includes('FLAG_SHOW_WALLPAPER'));
  assert.ok(mainKt.includes('"grid"'));

  // SubtitleManager search candidates, per-media memory, offset, 16-64sp, 6 providers, auto-translate
  assert.ok(subMgrKt.includes('data class SubtitleCandidate'));
  assert.ok(subMgrKt.includes('fun searchSubtitlesForPlayer'));
  assert.ok(subMgrKt.includes('fun getSubtitleOffset'));
  assert.ok(subMgrKt.includes('fun saveRememberedSubtitle'));
  assert.ok(subMgrKt.includes('fun autoTranslateToArabic'));
  assert.ok(subMgrKt.includes('class BatchFreeSubtitleTranslator'));
  assert.ok(subMgrKt.includes('class GeminiSubtitleTranslator'));
  assert.ok(subMgrKt.includes('64f'));
  assert.ok(overlayKt.includes('64f'));
  assert.ok(overlayKt.includes('cachedFillLayout'));
  assert.ok(overlayKt.includes('cachedStrokeLayout'));
  assert.ok(html.includes('grid-template-columns: repeat(6, minmax(0, 1fr))'));
  assert.ok(html.includes('subsource'));
  assert.ok(html.includes('subscene'));
  assert.ok(html.includes('addic7ed'));
  assert.ok(html.includes('opensubtitles_org'));
  assert.ok(html.includes('opensubtitles_com'));
  assert.ok(html.includes('setPlayerAppearancePrefs'));

  // Minimalist icon-only player UI, 10s auto-hide, EXO picker, subtitle picker (Appliquer/Annuler), real quality dialog
  assert.ok(playerKt.includes('AUTO_HIDE_DELAY_MS = 10_000L'));
  assert.ok(playerKt.includes('showPlayerModePickerDialog'));
  assert.ok(playerKt.includes('subtitlePickerOverlay'));
  assert.ok(playerKt.includes('Appliquer'));
  assert.ok(playerKt.includes('Annuler'));
  assert.ok(playerKt.includes('applyQualityPresetToBuilder'));
  assert.ok(playerKt.includes('findBestMatchingServerForPreset'));
  assert.ok(playerKt.includes('strictStreamClient'));
  assert.ok(playerKt.includes('legacyFallbackStreamClient'));

  // Clock & movie time HUD, ar/fr/en strings, dark modal lists (no AlertDialog), safe external player
  assert.ok(playerKt.includes('hudClockText'));
  assert.ok(playerKt.includes('hudMovieTimeText'));
  assert.ok(playerKt.includes('fontFeatureSettings = "tnum"'));
  assert.ok(playerKt.includes('optionListOverlay'));
  assert.ok(playerKt.includes('object PlayerStrings'));
  assert.equal(playerKt.includes('AlertDialog'), false);
  assert.ok(playerKt.includes('override fun onResume()'));

  // Strict TLS in UpdateManager, MainActivity, and SubtitleManager + Keystore credential store
  const updateKt = fs.readFileSync('app/src/main/java/com/oemixy/app/UpdateManager.kt', 'utf8');
  assert.equal(updateKt.includes('trustAllSslFactory'), false);
  assert.equal(mainKt.includes('trustAllSslFactory'), false);
  assert.equal(subMgrKt.includes('trustAllSslFactory'), false);
  assert.ok(fs.existsSync('app/src/main/java/com/oemixy/app/SecureCredentialStore.kt'));

  // Version v11.1 (code 12) synced across Gradle, manifest, and index.html
  const gradle = fs.readFileSync('app/build.gradle.kts', 'utf8');
  const manifest = JSON.parse(fs.readFileSync('manifest.json', 'utf8'));
  assert.ok(gradle.includes('val appVersionCode = 12'));
  assert.ok(gradle.includes('val appVersionName = "11.1"'));
  assert.equal(manifest.version, 12);
  assert.equal(manifest.versionName, '11.1');
  assert.equal(manifest.sourcesVersion, 12);
  assert.ok(html.includes('v11.1'));
});


