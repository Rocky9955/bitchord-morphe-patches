# fake logd: prints what bionic programs in the chroot log.  usage: logd.py socket outfile
import socket,sys,os
p,o=sys.argv[1:3]
try: os.unlink(p)
except FileNotFoundError: pass
s=socket.socket(socket.AF_UNIX,socket.SOCK_DGRAM); s.setsockopt(socket.SOL_SOCKET,socket.SO_RCVBUF,1<<22); s.bind(p); os.chmod(p,0o666)
f=open(o,'w')
while True:
    d=s.recv(65536)
    b=d[11:]                       # id, tid, sec, nsec
    try: tag,msg=b[1:].split(b'\0')[:2]
    except ValueError: continue
    f.write('%s/%s: %s\n'%('??VDIWEF'[b[0]] if b[0]<8 else '?',tag.decode(errors='replace'),msg.decode(errors='replace'))); f.flush()
