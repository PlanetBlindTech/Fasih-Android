"""the finished recipes: recipe.py's, with each voice's measures, the model's symbols and what its reader needs;
pack.py [keys] -> /dev/shm/rec/<key>.fnr (gzip) and /dev/shm/rec/packs.json (sizes and checksums)"""
import sys,json,gzip,zlib,os,hashlib,numpy as np
from recipe import make,REC,OUT,CAT
H=os.path.dirname(os.path.abspath(__file__))
GAINS=json.load(open(H+'/gains.json'))   # what brings each voice to the level of Fasih's other neural voices in the app (measured by samples.py)
DICTS={'en':'en','fr':'fr en','de':'de en fr pl','es':'es en','pt':'pt en de es','pt-br':'pt en de es','tr':'tr en','ru':'ru en','nl':'nl en fr','da':'da en fr es it de','sw':'sw en','lg':'sw en','ms':'ms en','si':'si en','zh':'cmn en','el':'el en','fa':'fa en','ur':'ur en','hi':'hi en'}
READER={'en':'en-us','zh':'cmn','es':'es-419','lg':'sw'}
WORDS={'arz':'arz msa','apc':'apc msa arz','ars':'msa apc arz'}
dial=json.load(open(H+'/tinyvoca_dialects.json')); zh=json.load(open(H+'/tinyvoca_zh.json'))
def raw(b): return np.frombuffer(b,np.int8)
def extra(k,m,T):
    e=CAT[k]; sy=e['symbols']; l=e['language']; m['name']=k
    m['symbols']='\n'.join(sy); assert not any('\n' in x for x in sy)
    cal={v['n']:dict(v['cal'],gain_db=v['cal']['gain_db']+GAINS[k][str(v['n'])]) for v in e['voices']}
    if k=='enhd':          # it makes 48000 samples a second: measured by a program that played them as 24000
        for c in cal.values(): c['pace']/=2; c['eq']=[0,0,0]
    none={'gain_db':0,'pace':1,'eq':[0,0,0]}; per=[cal.get(i,none) for i in range(m['speakers'])]
    m['gain_db']=' '.join('%g'%c['gain_db'] for c in per); m['pace']=' '.join('%g'%c['pace'] for c in per); m['tone']=' '.join('%g'%x for c in per for x in c['eq'])
    both=l=='ar' and all(x in sy for x in ('ɹ','æ','ɪ','p')); d=e.get('dialect')
    m['language']=l
    if both: need='en fr' if 'œ̃' in sy or 'œ\u0303' in sy else 'en'; m['reader']='en-us'
    elif l in DICTS: need=DICTS[l]; m['reader']=READER.get(l,l)
    else: need=''
    if need:
        m['es.dicts']=need
        for x in need.split(): T['es.dict.'+x]=raw(gzip.open(f'{H}/esdata/{x}_dict.gz').read())
        T['es.tables']=raw(gzip.open(H+'/esdata/phontab.gz').read()); T['es.programs']=raw(gzip.open(H+'/esdata/phonindex.gz').read())
    if d:
        m['dialect']=d; m['words']=WORDS[d]; m['own_words']='\n'.join(a+' '+b for a,b in dial['words'][d].items()); m['kept_q']=' '.join(dial['q'].get(d,[]))
        assert not any(' ' in a for a in dial['words'][d])
        for x in WORDS[d].split(): T['words.'+x]=raw(zlib.decompress(open(f'{H}/tinyvoca_{x}.dat','rb').read()))
    if l=='zh': m['pinyin']='\n'.join(a+' '+b for a,b in zh.items())
if __name__=='__main__':
    P=json.load(open(REC+'/packs.json')) if os.path.exists(REC+'/packs.json') else {}
    for k in sys.argv[1:] or CAT:
        make(k,extra); r=open(f'{REC}/{k}.fnr','rb').read(); z=gzip.compress(r,9,mtime=0); open(f'{REC}/{k}.fnr','wb').write(z); f=open(f'{OUT}/{k}.fnv','rb').read()
        P[k]={'recipe':[len(z),hashlib.sha256(z).hexdigest()],'voice':[len(f),hashlib.sha256(f).hexdigest()]}; print(k,P[k]['recipe'][0],P[k]['voice'][0],flush=True)
        json.dump(P,open(REC+'/packs.json','w'),indent=1)
