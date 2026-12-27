"""compiled model -> voice.fnv (host copy). usage: emit.py key..."""
import sys,struct,zlib,json,numpy as np,os
from compile import compile_,Graph,fval
CAT={e['key']:e for e in json.load(open('work/tinyvoca/tinyvoca_catalog.json'))['models']}
OUT='/dev/shm/tf'
def num(x): return repr(float(np.float32(x))) if not float(x).is_integer() else str(int(x)) if abs(x)<1e15 else repr(float(x))
def pan(W):                                    # [in,out] -> panels of 8 outputs
    i,o=W.shape; e=np.zeros(((o+7)//8*8,i),np.float32); e[:o]=W.T; return e.reshape(-1,8,i).transpose(0,2,1).copy()
def emit(key,g=None):
    g=g or compile_(key); e=CAT[key]; C=g.C; T={}; O={}; ids={}; lines=[]
    def vid(x):
        if x=='' : return '-'
        if x in C: return const(x)
        return ids.setdefault(x,str(len(ids)))
    seen={}
    def const(x):
        a=np.asarray(C[x])
        if x in seen: return seen[x]
        if a.dtype.kind in 'iub': s='i'+'x'.join(map(str,a.shape))+':'+','.join(str(int(v)) for v in a.reshape(-1)); assert a.size<5000
        elif a.size<=8: s='f'+'x'.join(map(str,a.shape))+':'+','.join(num(v) for v in a.reshape(-1))
        else:
            b=a.astype(np.float32); 
            while b.ndim>3: assert b.shape[0]==1; b=b[0]
            s=f't{len(T)}'; T[s]=b; O[s]=('raw',x)
        seen[x]=s; return s
    n_=[0]
    def W(p,w,b=None):
        T[p+'.m']=pan(C[w].astype(np.float32)); O[p+'.m']=('lin',w)
        if b: T[p+'.b']=C[b].astype(np.float32).reshape(-1); O[p+'.b']=('raw',b)
    def LN(p,a): T[p+'.g']=C[a[0]].astype(np.float32); T[p+'.b']=C[a[1]].astype(np.float32); O[p+'.g']=('raw',a[0]); O[p+'.b']=('raw',a[1])
    def DW(p,a): T[p+'.w']=C[a[0]].astype(np.float32); T[p+'.b']=C[a[1]].astype(np.float32); O[p+'.w']=('dw',a[0]); O[p+'.b']=('raw',a[1])
    for n in g.n:
        op,i,o,a=n.op,n.i,n.o,n.a; k={}; p=f'w{len(lines)}'; ins=None
        if op=='LayerNormalization': op='LayerNorm'; c=C[i[1]].size; LN(p,i[1:]); k=dict(w=p,eps=num(a['epsilon'])); k['in']=c; ins=i[:1]
        elif op=='lin': W(p,*i[1:]); k={'w':p,'in':C[i[1]].shape[0],'out':C[i[1]].shape[1],'fine':1}; ins=i[:1]
        elif op=='ffn': raise SystemExit(f'{key}: a loose pair of layers')
        elif op=='conv': W(p,*i[1:]); k={'w':p,'in':C[i[1]].shape[0]//a['k'],'out':C[i[1]].shape[1],'k':a['k']}; ins=i[:1]
        elif op=='dw': DW(p,i[1:]); k={'w':p,'in':C[i[1]].shape[1],'d':a['d']}; ins=i[:1]
        elif op=='block':
            c=a['c']; hd=[h for h in a['cand'] if h>1 and c%h==0 and h!=3] or [3]; hd=max(hd) if len(hd)>1 else hd[0]
            LN(p+'.n1',i[1:3]); W(p+'.qkv',*i[3:5]); W(p+'.o',*i[5:7]); LN(p+'.n2',i[7:9]); DW(p+'.dw',i[9:11]); W(p+'.f1',*i[11:13]); W(p+'.f2',*i[13:15])
            k={'w':p,'in':c,'heads':a.get('heads',hd),'wide':C[i[11]].shape[1],'eps':num(a['eps'])}; ins=i[:1]
            if a['halves']: k['halves']=1
        elif op=='cnx':
            DW(p+'.dw',i[1:3]); LN(p+'.n1',i[3:5]); W(p+'.f1',*i[5:7]); W(p+'.f2',*i[7:9]); c=C[i[3]].size
            k={'w':p,'in':c,'wide':C[i[5]].shape[1],'eps':num(a['eps']),'d':a['d']}; ins=i[:1]
            if len(i)>9: T[p+'.g']=C[i[9]].astype(np.float32).reshape(-1); O[p+'.g']=('raw',i[9]); k['gamma']=1
        elif op in('stft','istft'): T[p]=C[i[1]].astype(np.float32); O[p]=('raw',i[1]); k=dict(w=p,**a); ins=i[:1]
        elif op=='pulses': k={x:num(v) for x,v in a.items()}
        elif op=='Cast': k={'to':{1:0,10:0,11:0,6:1,7:1,9:2}[a['to']]}
        elif op=='ConstantOfShape': op='Full'; v=np.asarray(a['value']).reshape(-1)[0]; k={'v':num(v)}; k.update({'real':1} if np.asarray(a['value']).dtype.kind=='f' else {})
        elif op=='RandomNormalLike': op='Noise'
        elif op=='ScatterElements': assert a['reduction']=='add' and a['axis']==1; op='ScatterAdd'
        elif op in('ReduceSum','ReduceMean'):
            if a.get('axes'): x=g.new('ax'); C[x]=np.array(a['axes']); i=i[:1]+[x]
            k={'keep':a.get('keepdims',1)}
        elif op in('Concat','Gather','GatherElements','Split','Softmax'): k={'axis':a.get('axis',0 if op!='Softmax' else -1)}
        elif op=='Flatten': k={'axis':a.get('axis',1)}
        elif op=='Transpose': k={'p':''.join(map(str,a['perm']))}
        elif op=='Pad': k={'m':{'constant':0,'edge':1,'reflect':2}[a.get('mode','constant')]}; assert len(i)<3 or not i[2] or fval(g,i[2])==0; ins=i[:2]
        elif op=='AveragePool': k={'k':a['kernel_shape'][0]}; assert a['strides']==[1] and a.get('pads',[0,0])==[0,0]
        elif op=='Resize': assert a['mode']=='linear' and a['coordinate_transformation_mode']=='half_pixel'; ins=[i[0],i[3]]
        elif op in('Conv','ConvTranspose'): k={'h':a['strides'][0],'pad':a.get('pads',[0,0])[0]}; assert len(i)==2
        elif op=='Mod': assert not a.get('fmod')
        elif op in('Min','Max','Sum') and len(i)!=2: raise SystemExit('Min of many')
        elif op in('Squeeze','Unsqueeze') and a.get('axes'): x=g.new('ax'); C[x]=np.array(a['axes']); i=i+[x]
        elif op=='CumSum': assert not a.get('exclusive') and not a.get('reverse')
        elif a and op not in('take','Shape','Reshape'): raise SystemExit(f'{key}: {n}')
        lines.append('\t'.join([op,' '.join(vid(x) for x in o),' '.join(vid(x) for x in (ins if ins is not None else i)),','.join(f'{x}={v}' for x,v in k.items())]))
    need=['tokens','stress','voice','speed','pitch_shift','pitch_range']
    hop=[int(n.a['hop']) for n in g.n if n.op=='pulses']; ist=[n for n in g.n if n.op=='istft']; hop=hop[0] if hop else ist[-1].a['h']
    rate=[int(n.a['rate']) for n in g.n if n.op=='pulses']; rate=rate[0] if rate else 24000
    meta={'arch':'tiny','name':key,'rate':rate,'hop':hop,'speakers':max(v['n'] for v in e['voices'])+1,'tokens':len(e['symbols']),'longest':512,'own_pitch':int('pitch_shift' in g.inp and not e.get('no_pitch')),
          'inputs':' '.join(ids.get(x,'-') for x in need),'sound':ids[g.out[0]],'durations':ids[g.out[1]],'program':'\n'.join(lines)}
    return meta,T,O,g
def write(path,meta,T):
    st=lambda s: struct.pack('<I',len(s.encode()))+s.encode()
    tab=struct.pack('<I',len(meta))+b''.join(st(k)+st(str(v)) for k,v in meta.items())+struct.pack('<I',len(T)); data=bytearray()
    for k,v in T.items():
        data+=b'\0'*(-len(data)%64); b=np.ascontiguousarray(v).tobytes(); assert v.dtype in(np.float32,np.int8)
        tab+=st(k)+struct.pack('<II',2 if v.dtype==np.int8 else 0,v.ndim)+struct.pack('<III',*(list(v.shape)+[1,1,1])[:3])+struct.pack('<QQ',len(data),len(b)); data+=b
    tab+=b'\0'*(-(32+len(tab))%64); body=tab+bytes(data); rest=struct.pack('<IQQ',0,32+len(body),32+len(tab))
    open(path,'wb').write(b'FNRL'+struct.pack('<II',1,zlib.crc32(body,zlib.crc32(rest)))+rest+body)
if __name__=='__main__':
    os.makedirs(OUT,exist_ok=True)
    for k in sys.argv[1:] or CAT:
        try: m,T,O,g=emit(k)
        except SystemExit as x: print('!!',x); continue
        write(f'{OUT}/{k}.fnv',m,T); print(k,len(m['program']),len(T),'%.1f MB'%(os.path.getsize(f'{OUT}/{k}.fnv')/1e6),{x:m[x] for x in('rate','hop','own_pitch','speakers','tokens')},[l.split('heads=')[1].split(',')[0] for l in m['program'].split('\n') if 'heads=' in l][::5],flush=True)
