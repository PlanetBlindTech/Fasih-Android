#!/usr/bin/env python3
"""phonon_recipe.py <model.safetensors> <voice.fnv> <out.fnr>: how to make the voice file from the model as Gradium publishes it.

The phone downloads the model from Gradium's page, and this small file from ours, and writes the voice file from the two. Nothing
is computed there but the product of a row and its scale: numbers are only moved, so the result is the same file, byte for byte.
  "FNPR", u32 version 1, u64 size of the model, u64 size of the voice file, u32 steps; then each step:
  u8 0: u64 n, n bytes to write as they are
  u8 1: u8 source type (0 f32, 1 f16, 2 bf16), u8 type to write (0 f32, 1 f16), u32 panel, u32 r1 r2 c1 c2 (rows r1*r2, columns
        c1*c2), u64 place of the first number in the model's file, i64 steps (in numbers) R1 R2 C1 C2, u64 numbers of the tensor from
        that place's tensor start (tensor start, count), u32 scales (0 or r1*r2) and as many f32
        written: for each panel of rows, for each column, the panel's rows (0 past the last row)."""
import sys,json,struct
import numpy as np
S,F,O=sys.argv[1:4]
s=np.memmap(S,np.uint8,'r'); n=struct.unpack('<Q',s[:8].tobytes())[0]; H=json.loads(s[8:8+n].tobytes()); H.pop('__metadata__',None); B=8+n
f=open(F,'rb').read(); size,start=struct.unpack('<QQ',f[16:32]) if False else struct.unpack('<QQ',f[16:32])
p=32
def u32():
    global p; p+=4; return struct.unpack('<I',f[p-4:p])[0]
def txt():
    global p; n=u32(); p+=n; return f[p-n:p]
meta={}
for _ in range(u32()): k=txt().decode(); meta[k]=txt()
T=[]
for _ in range(u32()):
    k=txt().decode(); t,nd,a,b,c=struct.unpack('<5I',f[p:p+20]); at,ln=struct.unpack('<QQ',f[p+20:p+36]); p+=36; T.append((k,t,start+at,ln))
DT={'F32':0,'F16':1,'BF16':2}
def src(k): h=H[k]; return DT[h['dtype']],B+h['data_offsets'][0],h['shape']
def nums(t,at,c):
    if t==0: return np.frombuffer(s[at:at+4*c].tobytes(),'<f4')
    if t==1: return np.frombuffer(s[at:at+2*c].tobytes(),'<f2').astype('f4')
    return (np.frombuffer(s[at:at+2*c].tobytes(),'<u2').astype('u4')<<16).view('f4')
L='flow_lm.'; N=L+'flow_net.'; M='mimi.decoder.model.'
ratios=meta['ratios'].split(); R=len(ratios); G={}
def lin(d,k,sc=None): G[d+'.m']=('lin',k+'.weight',sc)
for d,b,c in(('t',L+'transformer',int(meta['layers'])),('d','mimi.decoder_transformer.transformer',int(meta['d_layers']))):
    for i in range(c):
        q=f'{b}.layers.{i}.'; z=d=='d'
        lin(f'{d}{i}.qkv',q+'self_attn.in_proj'); lin(f'{d}{i}.o',q+'self_attn.out_proj',q+'layer_scale_1.scale' if z else None)
        lin(f'{d}{i}.f1',q+'linear1'); lin(f'{d}{i}.f2',q+'linear2',q+'layer_scale_2.scale' if z else None)
lin('in',L+'input_linear'); lin('fc',N+'cond_embed'); lin('fa',N+'final_layer.adaLN_modulation.1')
for i in range(int(meta['flow_blocks'])):
    q=N+f'res_blocks.{i}.'; lin(f'f{i}.a',q+'adaLN_modulation.1'); lin(f'f{i}.f1',q+'mlp.0'); lin(f'f{i}.f2',q+'mlp.2')
j=1; G['c0.m']=('conv',M+'0.conv.weight',None)
for i in range(R):
    G[f'u{i}.m']=('tconv',M+f'{j+1}.convtr.weight',None); G[f'r{i}.a.m']=('conv',M+f'{j+2}.block.1.conv.weight',None); G[f'r{i}.b.m']=('conv',M+f'{j+2}.block.3.conv.weight',None); j+=3
G['c1.m']=('conv',M+f'{j+1}.conv.weight',None); G['emb']=('rows',L+'condition_provider.conditioners.transcript_in_segment.embed.weight',None)
steps=[]; lit=bytearray(f[:start]); at=start; moved=0; left=[]
def flush():
    global lit
    if lit: steps.append(b'\0'+struct.pack('<Q',len(lit))+bytes(lit)); lit=bytearray()
for k,t,o,ln in T:
    assert o>=at; lit+=f[at:o]; at=o+ln; raw=f[o:o+ln]; ok=False
    if k in G and G[k][1] in H:
        kind,name,sc=G[k]; st,sa,sh=src(name); P=8; base=0; c=int(np.prod(sh))
        if kind=='lin': r1,r2,c1,c2=1,sh[0],1,sh[1]; X=(0,sh[1],0,1)
        elif kind=='rows': r1,r2,c1,c2=1,ln//(sh[1]*(4 if t==0 else 2)),1,sh[1]; X=(0,sh[1],0,1); P=1
        elif kind=='conv': a,b,q=sh; r1,r2,c1,c2=1,a,q,b; X=(0,b*q,1,q)
        else: a,b,q=sh; h=q//2; r1,r2,c1,c2=h,b,2,a; X=(1,q,-h,b*q); base=h
        rows=r1*r2; cols=c1*c2; v=nums(st,sa,c)
        r=np.arange(rows)[:,None]; q=np.arange(cols)[None]
        ix=base+(r//r2)*X[0]+(r%r2)*X[1]+(q//c2)*X[2]+(q%c2)*X[3]
        if ix.max()<c and ix.min()>=0:
            w=v[ix]; z=b''
            if sc: y=nums(*src(sc)[:2],rows); w=w*y[:,None]; z=y.astype('<f4').tobytes()
            e=np.zeros(((rows+P-1)//P*P,cols),'f4'); e[:rows]=w; e=e.reshape(-1,P,cols).transpose(0,2,1)
            ok=e.astype('<f4' if t==0 else '<f2').tobytes()==raw
            if ok:
                flush(); steps.append(b'\1'+struct.pack('<BB5IQ4qQII',st,t,P,r1,r2,c1,c2,base,*X,sa,c,len(z)//4)+z); moved+=ln
    if not ok:
        lit+=raw
        if ln>100000: left.append((k,ln))
lit+=f[at:]; flush()
out=b'FNPR'+struct.pack('<IQQI',1,len(s),len(f),len(steps))+b''.join(steps)
open(O,'wb').write(out); print(f'{O}: {len(out)/1e6:.2f} MB, {len(steps)} steps, {moved/1e6:.1f} MB from the model; written whole: {left}')
