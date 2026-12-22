import base64, re, subprocess, sys, time
import xml.etree.ElementTree as ET
PKG='com.nativefinds.app'; fails=[]
def sh(c,t=60): 
    try: return subprocess.run(['adb','shell',c],capture_output=True,text=True,timeout=t).stdout
    except subprocess.TimeoutExpired: return ''
def nodes():
    for _ in range(4):
        sh('uiautomator dump /sdcard/u.xml'); x=sh('cat /sdcard/u.xml')
        try: return [n.attrib for n in ET.fromstring(x[x.index('<?xml'):]).iter('node')]
        except Exception: time.sleep(1)
    return []
def texts(): return [t for n in nodes() for t in (n.get('text'),n.get('content-desc')) if t]
def tap(label,partial=False,scrolls=4):
    for i in range(scrolls+1):
        for n in nodes():
            for t in (n.get('text',''),n.get('content-desc','')):
                if t==label or (partial and label in t):
                    a,b,c,d=map(int,re.findall(r'\d+',n['bounds'])); 
                    if d>b: sh(f'input tap {(a+c)//2} {(b+d)//2}'); time.sleep(1.5); return True
        sh('input swipe 500 1500 500 800 400'); time.sleep(1)
    fails.append('no '+label); return False
def shot(name):
    p=subprocess.run(['adb','exec-out','screencap','-p'],capture_output=True).stdout; open('s.png','wb').write(p)
    subprocess.run(['convert','s.png','-resize','30%','-quality','55',name+'.jpg'])
    b=base64.b64encode(open(name+'.jpg','rb').read()).decode()
    for i in range(0,len(b),4000): print(f'IMG {name} {b[i:i+4000]}')
def alive(where):
    ok=bool(sh('pidof '+PKG).strip()); print('ALIVE' if ok else 'DEAD',where)
    if not ok: fails.append('crash '+where); print(subprocess.run('adb logcat -d -b crash | tail -60',shell=True,capture_output=True,text=True).stdout)
def route(r,wait=9):
    sh(f'am force-stop {PKG}'); time.sleep(1)
    sh(f'am start -n {PKG}/.MainActivity --es {EXTRA} {r!r}'); time.sleep(wait); alive(r)
    print('TEXT',r,texts()[:45]); shot(re.sub(r'\W','_',r))
EXTRA=sys.argv[1]
def sql(q): return sh(f"sqlite3 /data/data/{PKG}/databases/native-finds.db \"{q}\"")
subprocess.run('adb root; adb wait-for-device; adb install -g app.apk',shell=True)
subprocess.run('adb emu geo fix 174.7762 -41.2865',shell=True)
sh(f'am start -n {PKG}/.MainActivity'); time.sleep(15); alive('first start'); shot('start'); print('TEXT',texts())
sh(f'am force-stop {PKG}'); time.sleep(1)
D=f'/data/data/{PKG}/files/photos'
subprocess.run(['adb','push','bird.png','/data/local/tmp/b.png'])
u=sh(f'stat -c %U /data/data/{PKG}').strip()
sh(f'mkdir -p {D}; cp /data/local/tmp/b.png {D}/b.png; chown -R {u}:{u} {D}; restorecon -R /data/data/{PKG}/files')
print(sql(f"INSERT INTO finds(photoPath,createdAt,category,scientificName,commonName,confidence,idSource,regionPlaceId,notes,pendingPc) VALUES('{D}/b.png',1780000000000,'BIRD','Charadrius bicinctus','Banded Dotterel',0.8,'On-phone model',6803,'',0);"), sql('select id,scientificName from finds;'))
sql(f"INSERT INTO finds(photoPath,createdAt,category,scientificName,commonName,confidence,idSource,regionPlaceId,notes,pendingPc) VALUES('{D}/b.png',1770000000000,'BIRD','/m/0197mw','Turdus merula',0.9,'On-phone model',6803,'',0),('{D}/b.png',1770000000001,'BIRD','/m/x','Porphyrio melanotus melanotus',0.9,'On-phone model',6803,'',0);")
sh(f'am start -n {PKG}/.MainActivity'); time.sleep(8)
print('REPAIRED', sql('select id,scientificName,commonName,taxonId from finds;'))
print('RENAMED', sql('select id,scientificName from finds;'))
for r in ['find/1']: route(r,10)
tap('Set on map'); time.sleep(6); shot('picker'); print('TEXT picker',texts())
tap('Centre on me',scrolls=0); time.sleep(18); shot('picker2'); print('TEXT picker2',texts())
sh('input swipe 500 1200 700 1000 600'); time.sleep(3); shot('picker3'); print('TEXT picker3',texts())
tap('Use this spot',scrolls=0); time.sleep(3); alive('picked'); print('LOC',sql('select latitude,longitude,accuracyMeters from finds;')); print('TEXT after',texts()[:30])
route('edit/1',9)
tap('Move on map',scrolls=2); time.sleep(4); shot('editpicker'); sh('input keyevent 4'); time.sleep(2); print('TEXT back',texts()[:12])
tap('Re-identify'); time.sleep(30); alive('identify'); print('TEXT identified',texts()); shot('identified')
tap('I know what it is'); 
tap('Common, Māori or scientific name',scrolls=1); sh('input text kereru'); time.sleep(6); sh('input keyevent 111'); time.sleep(1)
print('TEXT search',texts()); shot('search')
tap('Hemiphaga novaeseelandiae',scrolls=2); time.sleep(5); print('TEXT chosen',texts()); shot('chosen')
tap('Save changes',scrolls=6); time.sleep(4); print('SAVED',sql('select scientificName,commonName,idSource,latitude from finds;'))
for r in ['map','library','settings','stats','nearby','listen?auto=true','count/0','species/Prosthemadera%20novaeseelandiae','finds']: route(r,9)
route('find/2',12); route('finds',9); route('settings',6); tap('Refresh all finds',scrolls=12); time.sleep(12); print('REFRESHED',sql('select id,scientificName,commonName,taxonId,establishment from finds;'))
route('listen?auto=true',9); tap('Stop and identify',partial=True,scrolls=0); time.sleep(20); alive('birdnet'); print('TEXT birdnet',texts()); shot('birdnet')
print('CRASHLOG',subprocess.run('adb logcat -d -b crash | tail -40',shell=True,capture_output=True,text=True).stdout)
print('FAILS',fails); sys.exit(1 if any(f.startswith('crash') for f in fails) else 0)
