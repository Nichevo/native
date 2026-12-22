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
APK,EXTRA=sys.argv[1:3]; N='base_'+APK[:-4]
def sql(q): return sh(f"sqlite3 /data/data/{PKG}/databases/native-finds.db \"{q}\"")
print(subprocess.run(f'adb root; adb wait-for-device; adb uninstall {PKG}; adb install -g {APK}',shell=True,capture_output=True,text=True))
sh(f'am start -n {PKG}/.MainActivity'); time.sleep(20); alive('start '+N); sh(f'am force-stop {PKG}')
D=f'/data/data/{PKG}/files/photos'
subprocess.run(['adb','push','bird.jpg','/data/local/tmp/b.jpg'])
u=sh(f'stat -c %U /data/data/{PKG}').strip()
sh(f'mkdir -p {D}; cp /data/local/tmp/b.jpg {D}/b.jpg; chown -R {u}:{u} {D}; restorecon -R /data/data/{PKG}/files')
sql(f"INSERT INTO finds(photoPath,createdAt,category,scientificName,commonName,confidence,idSource,regionPlaceId,notes,pendingPc) VALUES('{D}/b.jpg',1780000000000,'BIRD','Charadrius bicinctus','Banded Dotterel',0.8,'On-phone model',6803,'',0);")
route('edit/1',10); tap('Re-identify'); time.sleep(40); alive('identify '+N); sh('input swipe 500 1500 500 700 400'); time.sleep(1)
print('TEXT base',APK,texts()); shot(N)
tap('Save changes',scrolls=6); time.sleep(4); print('BASESAVED',APK,sql('select scientificName,commonName,idSource from finds;'))
sh(f'pm uninstall {PKG}'); print('BASEFAILS',fails)
