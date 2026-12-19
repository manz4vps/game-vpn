#!/bin/sh
unset LD_LIBRARY_PATH LD_PRELOAD
export PATH=/usr/sbin:/usr/bin:/sbin:/bin
export HOME=/root
mkdir -p /root/dropbear /etc/dropbear /var/log /run /tmp
chmod 1777 /tmp 2>/dev/null
if [ ! -f /root/dropbear/rsa ]; then
  echo "bikin host key RSA (sekali) ..."
  dropbearkey -t rsa -s 2048 -f /root/dropbear/rsa
fi
printf 'root:%s\n' "$APP_PASS" | chpasswd -c sha512 2>/dev/null \
  || printf 'root:%s\n' "$APP_PASS" | chpasswd -m 2>/dev/null \
  || printf 'root:%s\n' "$APP_PASS" | chpasswd
echo "dropbear start di port 25542"
exec dropbear -F -E -p 0.0.0.0:25542 -r /root/dropbear/rsa
