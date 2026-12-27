"""the 139 samples: text -> ids by the app's own classes (TT) -> sound by our engine -> mp3; /dev/shm/smp/<Language>/<code>.mp3"""
import json,subprocess,os,sys,numpy as np,re
sys.path.insert(0,'work/tinyvoca')
V=json.load(open('/dev/shm/rec/voices.json')); C={e['key']:e for e in json.load(open('work/tinyvoca/tinyvoca_catalog.json'))['models']}
exec(re.search(r'^LANG=.*$',open('work/tinyvoca/catalog.py').read(),re.M).group(0))
s=open('/tmp/a32/r/addon_src/synthDrivers/fasih/tinyvoca.py',encoding='utf8').read(); T=eval(re.search(r'CAL_TEXT\.update\((\{.*?\n\})\)',s,re.S).group(1))
T['en']='Hello, this is a sample of the voice. The weather is lovely today, and the children are playing in the garden.'
T['fr']="Bonjour, voici un exemple de la voix. Il fait très beau aujourd'hui, et les enfants jouent dans le jardin."
MSA='أَهْلًا بِكُمْ، هَذَا مِثَالٌ عَلَى صَوْتٍ جَدِيدٍ فِي فَصِيحٍ، يَقْرَأُ لَكُمُ ٱلرَّسَائِلَ وَٱلْأَخْبَارَ وَٱلْكُتُبَ بِوُضُوحْ.'
A={'msa':MSA,'bi':MSA+' وَيَقْرَأُ ٱلْإِنْجِلِيزِيَّةَ أَيْضًا: Thank you for using this app.','ars':'هلا والله، كيف حالك اليوم؟ صرت أقرا لك الرسايل بلهجتنا، وأقرا الإنجليزي بعد: Thank you for using this app.','arz':'إزيك، عامل إيه النهارده؟ بقيت بقرا لك الرسايل باللهجة المصرية، وبقرا الإنجليزي كمان: Thank you for using this app.','apc':'مرحبا، كيفك اليوم؟ هلق صرت إقرا لك الرسايل باللهجة الشامية، وبقرا الإنجليزي كمان: Thank you for using this app.'}
keys=sys.argv[1:] or list(dict.fromkeys(k for k,_ in V)); env=dict(os.environ,LD_LIBRARY_PATH='/dev/shm/jt'); env.pop('JAVA_TOOL_OPTIONS',None); env.pop('_JAVA_OPTIONS',None)
for k in keys:
    e=C[k]; l=e['language']; sy=e['symbols']; t=T.get(l) or T.get(l.split('-')[0]) if l!='ar' else A[e.get('dialect') or ('bi' if all(x in sy for x in('ɹ','æ','ɪ','p')) else 'msa')]
    parts=re.split('(?<=[،؟.:!?])\\s+',t) if l=='ar' else [t]
    open('in.txt','w').write('\n'.join(parts)+'\n'); subprocess.run(['java','-Djava.library.path=/dev/shm/jt','-cp','/dev/shm/jt/c','org.pbt.fasih.TT',f'/dev/shm/tf/{k}.fnv','in.txt','ids.txt','1','1'],env=env,check=True,capture_output=True)
    ids='|'.join(open('ids.txt').read().split('\n')[:-1]); vs=[x.split(',') for q,x in V if q==k]; open('w.txt','w').write(''.join(f"{x[3]} {x[0]}\t{ids}\n" for x in vs))
    print(k,subprocess.run(['/dev/shm/olde/wav',f'/dev/shm/tf/{k}.fnv','-','w.txt','./','50'],capture_output=True,text=True).stdout,flush=True); d=LANG[l]; os.makedirs(d,exist_ok=True)
    for x in vs: subprocess.run(['ffmpeg','-v','error','-y','-f','f32le','-ar','24000','-ac','1','-i',x[0]+'.f32','-b:a','48k',f'{d}/{x[0]}.mp3'],check=True); os.remove(x[0]+'.f32')
