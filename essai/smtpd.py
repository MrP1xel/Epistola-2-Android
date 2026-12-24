# Petit SMTP TLS qui accepte tout et garde les messages.
import socket,ssl,threading,time
c=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); c.load_cert_chain('/tmp/imapd/srv.crt','/tmp/imapd/srv.key')
s=socket.create_server(('127.0.0.1',9465))
def serve(x):
    try:
        x=c.wrap_socket(x,server_side=True); f=x.makefile('rwb')
        def say(t): f.write(t.encode()+b'\r\n'); f.flush()
        say('220 essai')
        while l:=f.readline():
            u=l.decode('latin1').strip().upper()
            if u.startswith('EHLO'): say('250-essai\r\n250 AUTH PLAIN LOGIN')
            elif u.startswith('AUTH'): say('235 ok')
            elif u=='DATA':
                say('354 go'); d=b''
                while (l:=f.readline())!=b'.\r\n': d+=l
                open('/tmp/imapd/recu-%d.eml'%time.time(),'wb').write(d); say('250 ok')
            elif u=='QUIT': say('221 bye'); break
            else: say('250 ok')
    except Exception as e: print(e,flush=True)
while True: threading.Thread(target=serve,args=(s.accept()[0],),daemon=True).start()
