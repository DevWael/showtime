#!/usr/bin/env python3
"""Makes design/html short enough to read: one file per page, without repeated styles and with each drawing as [S12 46x46].

    python3 tools/condense_design.py OUT_DIR

OUT_DIR/svgs.json says what each S number is. ABS, REL, FLEX, br, fs, fw, lh, bg and TNUM stand for the CSS they replace.
"""
import re,glob,os,sys,collections,json
OUT=sys.argv[1]; os.makedirs(OUT,exist_ok=True)
D=os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),'design/html/')
svgs=collections.OrderedDict(); uses=collections.defaultdict(set); sizes=collections.defaultdict(collections.Counter)
REM=["box-sizing: border-box; ","display: flex; align-items: center; justify-content: center; gap: 14px; border: 0; margin: 0; padding: 0; font: inherit; cursor: pointer; text-decoration: none; "]
for f in sorted(glob.glob(D+'*.html')):
    n=os.path.basename(f)[:-5]
    if n=='MotionGuide':continue
    s=open(f).read()
    s=s[s.index('</style>')+8:s.index('</body>')]
    def r(m):
        b=m.group(0); tag=re.match(r'<svg[^>]*>',b).group(0)
        inner=b[len(tag):-6]
        vb=re.search(r'viewBox="([^"]*)"',tag).group(1)
        k=(vb,inner)
        if k not in svgs: svgs[k]='S%d'%len(svgs)
        uses[svgs[k]].add(n)
        w=re.search(r'width="([^"]*)"',tag);h=re.search(r'height="([^"]*)"',tag)
        st=re.search(r'style="([^"]*)"',tag); st=st.group(1) if st else ''
        st=st.replace('flex: none; display: block;','').strip()
        sz=(w.group(1) if w else '?')+'x'+(h.group(1) if h else '?')
        sizes[svgs[k]][sz]+=1
        return '[%s %s%s]'%(svgs[k],sz,' '+st if st else '')
    s=re.sub(r'<svg.*?</svg>',r,s,flags=re.S)
    for x in REM: s=s.replace(x,'@B ' if len(x)>40 else '')
    s=s.replace(' aria-hidden="true"','').replace('position: absolute','ABS').replace('position: relative','REL').replace('font-variant-numeric: tabular-nums','TNUM').replace('display: flex','FLEX').replace('font-weight','fw').replace('font-size','fs').replace('line-height','lh').replace('border-radius','br').replace('background','bg').replace('align-items: center','AIC').replace('justify-content','JC').replace('flex-direction','FD').replace('white-space: nowrap','NOWRAP').replace('px','')
    s=re.sub(r'\n+','\n',s)
    open(os.path.join(OUT,n),'w').write(s)
json.dump([[v,k[0],k[1],sorted(uses[v]),dict(sizes[v])] for k,v in svgs.items()],open(os.path.join(OUT,'svgs.json'),'w'),indent=0)
for k,v in svgs.items(): print(v,k[0],len(k[1]),dict(sizes[v]),len(uses[v]),','.join(sorted(uses[v])[:4]))
