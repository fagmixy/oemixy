import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';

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
  assert.equal(manifest.version, 10);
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
