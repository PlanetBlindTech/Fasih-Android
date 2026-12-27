"""our engine beside onnxruntime, the noise set to nothing: check.py [keys]"""
import onnx,onnxruntime as o,numpy as np,json,sys,os,subprocess,re
from onnx import helper
CAT={e['key']:e for e in json.load(open('work/tinyvoca/tinyvoca_catalog.json'))['models']}
K=[k for k in sys.argv[1:] if k[0]!='-'] or list(CAT); os.makedirs('/dev/shm/chk',exist_ok=True)
SAY=os.environ.get('SAY','/dev/shm/eb/tinysay'); KER=os.environ.get('KER','-')
def quiet(k):
    p=f'/dev/shm/chk/{k}.onnx'
    if not os.path.exists(p):
        m=onnx.load(f'/dev/shm/tv/{k}.onnx')
        for n in m.graph.node:
            if n.op_type=='RandomNormalLike':
                x,y=n.input[0],n.output[0]; n.CopyFrom(helper.make_node('Sub',[x,x],[y]))
        onnx.save(m,p)
    if k in('enk',) and not os.path.exists(p+'.f'):       # its rounding to 8 bits on the way taken out, as in ours
        m=onnx.load(p); I={i.name for i in m.graph.initializer}|{n.output[0] for n in m.graph.node if n.op_type=='Constant'}; Q={n.output[0]:n for n in m.graph.node if n.op_type=='QuantizeLinear'}
        for n in m.graph.node:
            if n.op_type=='DequantizeLinear' and n.input[0] in Q and n.input[0] not in I: x,y=Q[n.input[0]].input[0],n.output[0]; n.CopyFrom(helper.make_node('Identity',[x],[y]))
        onnx.save(m,p+'.f')
    if k=='enk': p+='.f'
    s=o.SessionOptions(); s.log_severity_level=4; s.intra_op_num_threads=1
    return o.InferenceSession(p,s,providers=['CPUExecutionProvider'])
for k in K:
    e=CAT[k]; V=len(e['symbols']); rng=np.random.default_rng(5)
    try: s=quiet(k)
    except Exception as x: s=None
    out=[]
    for j,(n,sp,sh,rg) in enumerate([(9,1.0,0.0,1.0),(60,1.3,0.1,1.0),(230,0.9,-0.15,1.4)][:int(os.environ.get('N','3'))]):
        t=rng.integers(1,V,n); st=(rng.random(n)<.2).astype(int); v=e['voices'][j%len(e['voices'])]['n']
        open(f'/dev/shm/chk/{k}.ids','w').write(' '.join(str(a+b*V) for a,b in zip(t,st)))
        r=subprocess.run([SAY,f'/dev/shm/tf/{k}.fnv',KER,os.environ.get('THR','1'),'0','/dev/shm/chk/'+k+'_',str(v),str(sp),str(sh),str(rg),'2',f'/dev/shm/chk/{k}.ids'],capture_output=True,text=True)
        if 'tokens' not in r.stdout: out.append(r.stdout[-200:]+r.stderr[-200:]); break
        y=np.fromfile(f'/dev/shm/chk/{k}_0.f32','<f4'); L=np.fromfile(f'/dev/shm/chk/{k}_0.len','<i4')
        if s is None: out.append('(no onnx) '+r.stdout.split('\n')[1]); continue
        feed={'tokens':t[None].astype(np.int64),'stress':st[None].astype(np.int64),'voice':np.array([v]),'speed':np.array([sp],np.float32),'pitch_shift':np.array([sh],np.float32),'pitch_range':np.array([rg],np.float32)}
        import time; t0=time.time(); a,d=s.run(None,{i.name:feed[i.name].reshape([1]*len(i.shape) if i.name not in('tokens','stress') else feed[i.name].shape) for i in s.get_inputs()}); dt=time.time()-t0
        a=a.reshape(-1); hop=len(a)//max(1,int(d.sum())); same=len(a)==len(y) and (d.reshape(-1)*hop==L).all()
        snr=10*np.log10((a.astype(float)**2).sum()/max(1e-30,((a.astype(float)-y)**2).sum())) if len(a)==len(y) else None
        out.append(f"{'ok' if same else 'LEN %d %d'%(len(a),len(y))} {snr if snr is None else round(float(snr),1)} dB {r.stdout.split(', ')[-1].split('x')[0].strip()}x (ort {len(a)/(24000 if k!='enhd' else 48000)/dt:.0f}x)")
    print(k,' | '.join(out),flush=True)
