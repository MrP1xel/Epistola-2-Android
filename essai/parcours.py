import subprocess as sp, time, re, glob, os, xml.etree.ElementTree as X
A=os.environ['ANDROID_HOME']+'/platform-tools/adb'; P='io.github.mrp1xel.epistola2'; D='/tmp/captures'; os.makedirs(D,exist_ok=True)
def sh(c,t=90): return sp.run([A,'shell',c],capture_output=True,text=True,timeout=t).stdout.strip()
def adb(*a): return sp.run([A,*a],capture_output=True,text=True,timeout=120).stdout
n=0
def shot(name):
    global n; n+=1
    open(f'{D}/{n:02}-{name}.png','wb').write(sp.run([A,'exec-out','screencap','-p'],capture_output=True).stdout); print('capture',name,flush=True)
def nodes():
    sh('uiautomator dump /sdcard/u.xml'); t=sh('cat /sdcard/u.xml')
    try: return list(X.fromstring(t[t.index('<?xml'):].encode()).iter('node'))
    except Exception: return []
def mid(e): a,b,c,d=map(int,re.findall(r'\d+',e.get('bounds'))); return (a+c)//2,(b+d)//2
def find(t,exact=False): return [e for e in nodes() if any((v==t if exact else t in v) for v in (e.get('text',''),e.get('content-desc','')))]
def tap(t,exact=False,wait=30):
    end=time.time()+wait
    while time.time()<end:
        f=find(t,exact)
        if f: x,y=mid(f[-1]); sh(f'input tap {x} {y}'); time.sleep(1.5); return True
        time.sleep(1)
    print('ABSENT',t,[e.get('text') or e.get('content-desc') for e in nodes() if e.get('text') or e.get('content-desc')][:60]); shot('absent'); return False
def fields(): return [e for e in nodes() if e.get('class')=='android.widget.EditText']
def fill(i,text):
    f=fields()
    if i>=len(f): print('CHAMPS',len(f),i); shot('champs'); return
    x,y=mid(f[i]); sh(f'input tap {x} {y}'); time.sleep(.7); sh('input keyevent 123'); time.sleep(.4); sh('input keyevent '+'67 '*24); sh('input keyevent '+'112 '*24); sh(f"input text '{text}'"); time.sleep(.5)
try:
    adb('wait-for-device')
    while sh('getprop sys.boot_completed')!='1': time.sleep(3)
    time.sleep(15); adb('root'); time.sleep(3); adb('wait-for-device')
    H=glob.glob('/tmp/imapd/*.0')[0]; h=os.path.basename(H); adb('push',H,'/data/local/tmp/')
    print(sh(f'''settings put secure show_ime_with_hard_keyboard 0; mkdir -p /data/local/tmp/cac; cp /apex/com.android.conscrypt/cacerts/* /data/local/tmp/cac/; cp /data/local/tmp/{h} /data/local/tmp/cac/
mount -t tmpfs tmpfs /system/etc/security/cacerts; cp /data/local/tmp/cac/* /system/etc/security/cacerts/; chmod 644 /system/etc/security/cacerts/*; chcon u:object_r:system_file:s0 /system/etc/security/cacerts /system/etc/security/cacerts/*
for p in 1 $(pidof zygote64) $(pidof zygote); do for d in /apex/com.android.conscrypt /apex/com.android.conscrypt@*; do nsenter --mount=/proc/$p/ns/mnt -- mount --bind /system/etc/security/cacerts $d/cacerts; done; done
dumpsys package com.google.android.webview | grep -m1 versionName'''))
    print(adb('install','-g','e.apk')); print(sh(f'am start -W -n {P}/.MainActivity')); time.sleep(6); shot('accueil')
    fill(0,'moi@exemple.test'); fill(1,'secret'); tap('Vérifier les serveurs'); sh('input swipe 500 1800 500 700 300'); time.sleep(1.5)
    f=fields(); k=len(f)-4
    for j,v in enumerate(['10.0.2.2','9993','10.0.2.2','9465']): fill(k+j,v)
    shot('serveurs'); sh('input swipe 500 1800 500 400 300'); time.sleep(1); tap('Ajouter',True); time.sleep(12); shot('reception')
    tap('Comptes et dossiers'); time.sleep(1); tap('Aide',True); time.sleep(3); shot('sommaire'); tap('Trier et ranger'); time.sleep(5); shot('aide'); sh('input swipe 500 1800 500 700 300'); time.sleep(2); shot('aide2')
except Exception as e:
    import traceback; traceback.print_exc(); shot('erreur')
print(sh('logcat -d | grep -E "FATAL|AndroidRuntime: |Render process|SIGTRAP" | tail -40'))
