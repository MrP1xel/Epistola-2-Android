import imaplib,ssl,time,sys
from email.message import EmailMessage
c=ssl.create_default_context(cafile='/tmp/imapd/ca.crt'); c.check_hostname=False; c.verify_flags&=~ssl.VERIFY_X509_STRICT
i=imaplib.IMAP4_SSL('127.0.0.1',9993,ssl_context=c); i.login('moi@exemple.test','secret')
def add(n,html=None,img=False,old=0):
    m=EmailMessage(); m['From']='Claire Fontaine <claire@exemple.test>'; m['To']='moi@exemple.test'; m['Subject']=n; m['Date']=__import__('email.utils',fromlist=['x']).formatdate(time.time()-old); m['Message-ID']='<%s@x.test>'%abs(hash(n+str(time.time())))
    m.set_content('Bonjour,\n\nVoici un message. https://exemple.test/page\n')
    if html: m.add_alternative(html,subtype='html')
    if img: m.add_attachment(open('/tmp/imapd/montagne.png','rb').read(),maintype='image',subtype='png',filename='montagne.png')
    i.append('INBOX','',None,m.as_bytes())
if len(sys.argv)>1: add(sys.argv[1])
else:
    for k in range(30): add('Ancien message %d'%k,old=86400*(k+2))
    add('Lettre en couleurs',html='<html><body style="font-family:sans-serif"><div style="background:#B3312A;color:#fff;padding:20px"><h1>Bonne nouvelle</h1></div><p>Un texte <b>mis en forme</b> avec <a href="https://exemple.test/a">un lien</a>.</p><table width="600"><tr><td style="background:#eee">Colonne de 600 px, comme dans une lettre commerciale</td></tr></table><img src="https://exemple.test/pixel.png"></body></html>',old=600)
    add('Photo du sommet',img=True,old=60)
