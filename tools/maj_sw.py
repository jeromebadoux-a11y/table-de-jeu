"""Régénère sw.js : liste des fichiers à garder hors ligne et numéro de version.
La version change dès qu'un fichier change, ce qui déclenche la mise à jour automatique sur la tablette."""
import os, json, hashlib, datetime
os.chdir(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'))
files = ['./', 'index.html', 'manifest.webmanifest', 'icon-180.png', 'icon-192.png', 'icon-512.png',
         'fonts/SourceSans3.woff', 'pdfjs/pdf.min.mjs', 'pdfjs/pdf.worker.min.mjs']
for d in ['pdfjs/cmaps', 'pdfjs/standard_fonts']:
    files += [d + '/' + f for f in sorted(os.listdir(d))]
h = hashlib.sha1()
for f in files[1:]:
    h.update(open(f, 'rb').read())
ver = datetime.date.today().isoformat() + '-' + h.hexdigest()[:6]
sw = """// Table de jeu – fonctionnement hors ligne (fichier généré par tools/maj_sw.py)
const CACHE='table-de-jeu-%s';
const FILES=%s;
self.addEventListener('install',e=>{e.waitUntil(caches.open(CACHE).then(c=>c.addAll(FILES.map(f=>new Request(f,{cache:'reload'})))).then(()=>self.skipWaiting()))});
self.addEventListener('activate',e=>{e.waitUntil(caches.keys().then(ks=>Promise.all(ks.filter(k=>k!==CACHE).map(k=>caches.delete(k)))).then(()=>self.clients.claim()))});
self.addEventListener('fetch',e=>{const r=e.request;if(r.method!=='GET')return;
  e.respondWith(caches.match(r,{ignoreSearch:true}).then(hit=>hit||fetch(r).catch(()=>r.mode==='navigate'?caches.match('index.html'):Response.error())))});
""" % (ver, json.dumps(files))
open('sw.js', 'w').write(sw)
print('sw.js :', len(files), 'fichiers, version', ver)
