import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';

function loadSourceModule(relPath) {
  const code = fs.readFileSync(relPath, 'utf8');
  const windowObj = {
    StreamixySources: {},
    StreamixyHttp: {
      get: async () => ({ ok: false, status: 0, body: '' }),
      post: async () => ({ ok: false, status: 0, body: '' })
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
    console
  };
  vm.runInNewContext(code, context);
  return windowObj.StreamixySources;
}

test('All three sources register cleanly with complete sections and clean names', () => {
  const akwam = loadSourceModule('app/src/main/assets/sources/akwam.js').akwam;
  const fasel = loadSourceModule('app/src/main/assets/sources/faselhd.js').faselhd;
  const arabseed = loadSourceModule('app/src/main/assets/sources/arabseed.js').arabseed;

  assert.equal(akwam.name.includes('المصدر الرئيسي'), false);
  assert.equal(akwam.name, 'أكوام • Akwam');
  assert.equal(fasel.name, 'فاصل إعلاني • FaselHD');
  assert.equal(arabseed.name, 'عرب سيد • ArabSeed');

  assert.ok(akwam.getSections().length >= 25);
  assert.ok(fasel.getSections().length >= 24);
  assert.ok(arabseed.getSections().length >= 28);
});

test('ArabSeed embed decoder, Dean Edwards unpacker, and media URL extraction work accurately', () => {
  const arabseed = loadSourceModule('app/src/main/assets/sources/arabseed.js').arabseed;

  const vidaraLink = 'https://m.myseed.pics/vid/?id=aHR0cHM6Ly92aWRhcmEudG8vZS9FR0dibDliRG9PZHFU';
  assert.equal(arabseed.__test.decodeEmbedLink(vidaraLink), 'https://vidara.to/e/EGGbl9bDoOdqT');

  const dlLink = 'https://m.myseed.tv/l/aHR0cHM6Ly9kLmFyYWJzZWVkLnRvcC9iYjNtNnFocjZkcXo=';
  assert.equal(arabseed.__test.decodeEmbedLink(dlLink), 'https://d.arabseed.top/bb3m6qhr6dqz');

  const packedSample = `eval(function(p,a,c,k,e,d){while(c--)if(k[c])p=p.replace(new RegExp('\\\\b'+c.toString(a)+'\\\\b','g'),k[c]);return p}('0="1://2.3/4/5.6";',7,7,'src|https|cdn|example|hls|master|m3u8'.split('|'),0,{}))`;
  const unpacked = arabseed.__test.unpackDeanEdwards(packedSample);
  assert.ok(unpacked.includes('https://cdn.example/hls/master.m3u8'));

  const streams = arabseed.__test.extractMediaUrlsFromText(unpacked, 'https://cdn.example/', 'TestUA');
  assert.equal(streams.length, 1);
  assert.equal(streams[0].url, 'https://cdn.example/hls/master.m3u8');
  assert.equal(streams[0].label, 'تلقائي (Master HLS)');
});

test('index.html and manifest.json enforce UI cleanliness, 24h clock, theme toggle, and exit dialog', () => {
  const html = fs.readFileSync('app/src/main/assets/index.html', 'utf8');
  const manifest = JSON.parse(fs.readFileSync('manifest.json', 'utf8'));

  assert.equal(manifest.version, 4);
  assert.deepEqual(manifest.files, [
    'index.html',
    'sources/akwam.js',
    'sources/faselhd.js',
    'sources/arabseed.js'
  ]);

  assert.equal(html.includes('fagmixy/streamixy'), false);
  assert.equal(html.includes('المصدر الرئيسي'), false);
  assert.equal(html.includes('الحالة:'), false);
  assert.equal(html.includes('عدد الأقسام:'), false);
  assert.equal(html.includes('الأقسام مستخرجة'), false);
  assert.equal(html.includes('AM'), false);
  assert.equal(html.includes('PM'), false);
  assert.ok(html.includes('هل تريد الخروج من التطبيق؟'));
  assert.ok(html.includes('واجهة شفافة'));
  assert.ok(html.includes('واجهة سوداء'));
});
