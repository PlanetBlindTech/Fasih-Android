"""voice.fnv as steps over the published .onnx (tools/phonon_recipe.py's format; version 2 adds 8-bit sources):
recipe.py key... -> /dev/shm/rec/<key>.fnr ; checks that the steps give the same file"""
import sys,struct,json,os,hashlib,numpy as np
from emit import emit,write,CAT,OUT
REC='/dev/shm/rec'; os.makedirs(REC,exist_ok=True); os.makedirs(OUT,exist_ok=True)
def simulate(rec,F):
    r=rec; assert r[:4]==b'FNPR'; p=4; ver,sz,size,n=struct.unpack('<IQQI',r[p:p+24]); p+=24; out=bytearray(); assert sz==len(F)
    for _ in range(n):
        k=r[p]; p+=1
        if k==0: m,=struct.unpack('<Q',r[p:p+8]); p+=8; out+=r[p:p+m]; p+=m; continue
        st,t,P,r1,r2,c1,c2=struct.unpack('<BB5I',r[p:p+22]); p+=22; base,a,b,c,d,at,cnt=struct.unpack('<Q4qQI',r[p:p+52]); p+=52; ns,=struct.unpack('<I',r[p:p+4]); p+=4; sc=np.frombuffer(r[p:p+4*ns],'<f4'); p+=4*ns
        if st>=3: z,=struct.unpack('<i',r[p:p+4]); p+=4
        v=np.frombuffer(F,{0:'<f4',3:'i1',4:'u1'}[st],cnt,at)
        if st>=3: v=(v.astype(np.int32)-z).astype(np.float32)
        rows,cols=r1*r2,c1*c2; ri=np.arange(rows)[:,None]; q=np.arange(cols)[None]; w=v[base+(ri//r2)*a+(ri%r2)*b+(q//c2)*c+(q%c2)*d]
        if ns: w=w*sc[:,None]
        e=np.zeros(((rows+P-1)//P*P,cols),'<f4'); e[:rows]=w; out+=e.reshape(-1,P,cols).transpose(0,2,1).tobytes()
    assert len(out)==size; return bytes(out)
def make(k,extra=None):
    m,T,O,g=emit(k)
    if extra: extra(k,m,T)
    write(f'{OUT}/{k}.fnv',m,T); f=open(f'{OUT}/{k}.fnv','rb').read(); F=open(f'/dev/shm/tv/{k}.onnx','rb').read()
    p=32
    def u32():
        nonlocal p; p+=4; return struct.unpack('<I',f[p-4:p])[0]
    def txt():
        nonlocal p; n=u32(); p+=n; return f[p-n:p]
    start=struct.unpack('<Q',f[24:32])[0]
    for _ in range(u32()): txt(); txt()
    L=[]
    for _ in range(u32()):
        n=txt().decode(); t,nd,a,b,c=struct.unpack('<5I',f[p:p+20]); at,ln=struct.unpack('<QQ',f[p+20:p+36]); p+=36; L.append((n,start+at,ln))
    steps=[]; lit=bytearray(f[:start]); at=start; big=[]
    def flush():
        nonlocal lit
        if lit: steps.append(b'\0'+struct.pack('<Q',len(lit))+bytes(lit)); lit=bytearray()
    where={}
    def find(b):
        if b not in where: where[b]=F.find(b)
        return where[b]
    for n,o,ln in L:
        lit+=f[at:o]; at=o+ln; raw=f[o:o+ln]; done=False
        if n in O and ln>=256:
            kind,x=O[n]; shape='plain'; src=x
            if x in g.org: shape,src=g.org[x]
            q=g.q8.get(src); A=q[3] if q else np.asarray(g.C.get(src,g.src.get(src)))
            if A is not None and not q: A=A.astype(np.float32) if A.dtype.kind=='f' else None
            if A is not None:
                pos=find(A.tobytes())
                if pos>=0:
                    s=A.shape; P=8 if kind=='lin' else 1; N=A.size
                    if kind=='lin' and shape=='conv': X=(1,s[0],s[2],s[1],0,s[1]*s[2],1,s[2]); ax=0
                    elif kind=='lin': X=(1,s[1],1,s[0],0,1,0,s[1]); ax=1
                    elif shape=='dw': X=(1,s[2],1,s[0],0,1,0,s[2]); ax=0
                    else: X=(1,1,1,N,0,0,0,1); ax=None
                    st=0; sc=b''; ns=0; z=b''
                    ok=True
                    if q:
                        st=3 if A.dtype==np.int8 else 4; v=q[1]; zp=q[2]; rows=X[0]*X[1]
                        ok=(np.unique(zp).size==1) and (v.size==1 or (ax is not None and kind=='lin' and v.size==rows)); v=np.repeat(v,rows) if v.size==1 else v
                        if ok: sc=v.astype('<f4').tobytes(); ns=len(v); z=struct.pack('<i',int(zp[0]))
                    if ok:
                        step=b'\1'+struct.pack('<BB5IQ4qQII',st,0,P,*X[:4],0,*X[4:],pos,N,ns)+sc+z
                        try: got=simulate(b'FNPR'+struct.pack('<IQQI',2,len(F),ln,1)+step,F)
                        except Exception as ee: got=None; print(k,n,ee)
                        if got==raw: flush(); steps.append(step); done=True
        if not done:
            lit+=raw
            if ln>20000: big.append((n,ln,O.get(n)))
    lit+=f[at:]; flush()
    rec=b'FNPR'+struct.pack('<IQQI',2 if g.q8 else 1,len(F),len(f),len(steps))+b''.join(steps)
    assert simulate(rec,F)==f
    open(f'{REC}/{k}.fnr','wb').write(rec); print(k,len(rec),'bytes',len(steps),'steps',len(f),big,flush=True); return m,T
if __name__=='__main__':
    for k in sys.argv[1:] or CAT: make(k)
