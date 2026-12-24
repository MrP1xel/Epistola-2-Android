set -e
mkdir -p /tmp/imapd/mail; cp essai/* /tmp/imapd; cd /tmp/imapd; chmod 777 . mail
openssl req -x509 -newkey rsa:2048 -nodes -keyout ca.key -out ca.crt -days 30 -subj "/CN=Essai Epistola" 2>/dev/null
openssl req -newkey rsa:2048 -nodes -keyout srv.key -out srv.csr -subj "/CN=10.0.2.2" 2>/dev/null
printf 'subjectAltName=IP:10.0.2.2\nextendedKeyUsage=serverAuth\n' > ext
openssl x509 -req -in srv.csr -CA ca.crt -CAkey ca.key -CAcreateserial -days 30 -extfile ext -out srv.crt 2>/dev/null
chmod 644 srv.key; cp ca.crt $(openssl x509 -subject_hash_old -noout -in ca.crt).0
sudo dovecot -c /tmp/imapd/dovecot.conf
nohup python3 -I smtpd.py > smtp.out 2>&1 &
sleep 2; python3 -I fill.py
