"""TinyCatalog.java from the catalogue and packs.json"""
import json
H='work/tinyvoca'; C=json.load(open(H+'/tinyvoca_catalog.json'))['models']; P=json.load(open('/dev/shm/rec/packs.json'))
LANG={'ar':'Arabic','en':'English','fr':'French','de':'German','es':'Spanish','pt-br':'Brazilian-Portuguese','pt':'Portuguese','tr':'Turkish','ru':'Russian','nl':'Dutch','da':'Danish','sw':'Swahili','ms':'Malay','si':'Sinhala','lg':'Luganda','zh':'Chinese','el':'Greek','uz':'Uzbek','fa':'Persian','ur':'Urdu','hi':'Hindi'}
SAME={'ar21prime':'ar21','frq':'fr','enk':'en'}; NEURAL={'sacsn':'sacs'}
order=['ar21','ar2','ar1','msa','arab','arcs','ar21prime','sacsn','sacs','arsa','levn','arzn']+[e['key'] for e in C if e['language']!='ar']
by={e['key']:e for e in C}; assert sorted(order)==sorted(by)
cnt={}; num={}; L=[]; V=[]
for k in order:
    e=by[k]; l=e['language']; code={'pt-br':'br'}.get(l,l)
    if l=='ar': code={'ars':'sa','apc':'lv','arz':'eg'}.get(e.get('dialect'),'sa' if k=='arsa' else 'ar')
    num[code]=num.get(code,0)+1; sy=e['symbols']; both=l=='ar' and all(x in sy for x in('ɹ','æ','ɪ','p'))
    also='fr' if both and 'œ̃' in sy else 'en' if both else ''
    url=e.get('url') or f"https://huggingface.co/{e['repo']}/resolve/{e['revision']}/{e['file']}"
    vs=[]
    for v in sorted(e['voices'],key=lambda v:v['n']):
        cnt[code]=cnt.get(code,0)+1; st=v.get('style') or ''; st='' if st.isdigit() or st in('second','third') else st
        vs.append(f"{code}{cnt[code]},{(v.get('gender') or '').lower()},{st},{v['n']}")
    p=P[k]
    L.append(f'''        add("{k}", "{LANG[l]}", "{code}", {num[code]}, "{e['author']}", "{e['license']}", "{SAME.get(k,'')}", "{also}",
                "{p['voice'][1]}", {p['voice'][0]}L,
                "{p['recipe'][1]}", {p['recipe'][0]}L,
                "{url}",
                "{e['sha256']}", {e['size']}L,
                "{' '.join(vs) if len(vs)<9 else ' '.join(vs[:16])+'"%s                + " %s'%(chr(10),' '.join(vs[16:]))}");''')
    for x in vs: V.append((k,x))
json.dump(V,open('/dev/shm/rec/voices.json','w')); print(len(V),num)
open('recon/Fasih/app/src/main/java/org/pbt/fasih/TinyCatalog.java','w').write('''package org.pbt.fasih;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Tiny Voca voices: one file for each model, written on the phone from the model where its author publishes it and a
 * small recipe of ours. Written by a script when the recipes were made: a recipe and its line here belong together.
 */
final class TinyCatalog {
    static final class Voice {
        /** "ar3": the name it has everywhere, the same in every interface language. */
        final String code;
        /** "f", "m", or "" when its author does not say. */
        final String gender;
        /** "news", "story"... or "". */
        final String style;
        final int speaker;

        Voice(String line) {
            String[] f = line.split(",", -1);
            code = f[0];
            gender = f[1];
            style = f[2];
            speaker = Integer.parseInt(f[3]);
        }
    }

    static final class Pack {
        final String key;
        /** Its language in the voice manager: "Arabic", "German"... */
        final String language;
        /** What its voices' names begin with: "ar" for formal Arabic, "sa", "lv" and "eg" for the dialects, "en"... */
        final String family;
        /** Its place among the packages of its family. */
        final int number;
        final String author;
        /** "" when its author states none. */
        final String license;
        /** The package that this one is a smaller copy of, or "". */
        final String smallerThan;
        /** What its Arabic voices read besides Arabic: "en", "fr" for both English and French, or "". */
        final String also;
        final String sha256;
        final long size;
        final String recipeSha;
        final long recipeSize;
        final String url;
        final String urlSha;
        final long urlSize;
        final List<Voice> voices = new ArrayList<>();

        Pack(String key, String language, String family, int number, String author, String license, String smallerThan, String also,
             String sha256, long size, String recipeSha, long recipeSize, String url, String urlSha, long urlSize, String voices) {
            this.key = key;
            this.language = language;
            this.family = family;
            this.number = number;
            this.author = author;
            this.license = license;
            this.smallerThan = smallerThan;
            this.also = also;
            this.sha256 = sha256;
            this.size = size;
            this.recipeSha = recipeSha;
            this.recipeSize = recipeSize;
            this.url = url;
            this.urlSha = urlSha;
            this.urlSize = urlSize;
            for (String v : voices.split(" ")) {
                this.voices.add(new Voice(v));
            }
        }

        /** The Egyptian model takes no wish about its tune. */
        boolean hasLiveliness() {
            return !key.equals("arzn");
        }

        boolean isDialect() {
            return family.equals("sa") && !also.isEmpty() || family.equals("lv") || family.equals("eg");
        }
    }

    /** By key, in the order of the lists. */
    static final Map<String, Pack> PACKS = new LinkedHashMap<>();

    static {
'''+'\n'.join(L)+'''
    }

    private TinyCatalog() {
    }

    private static void add(String key, String language, String family, int number, String author, String license, String smallerThan,
            String also, String sha256, long size, String recipeSha, long recipeSize, String url, String urlSha, long urlSize, String voices) {
        PACKS.put(key, new Pack(key, language, family, number, author, license, smallerThan, also, sha256, size, recipeSha, recipeSize,
                url, urlSha, urlSize, voices));
    }
}
''')
