import ftplib,json,os,re,time,urllib.request as R,urllib.error,concurrent.futures as C,http.cookiejar as CJ
U='https://musik.3dib.de/silvester/';H={'User-Agent':'Mozilla/5.0 (Linux; Android 14) Chrome/130'}
def call(o):
    t=time.time()
    try:
        with R.urlopen(R.Request(U+'api.php',json.dumps(o).encode(),{**H,'Content-Type':'application/json'}),timeout=20) as r:return r.status,json.loads(r.read()),time.time()-t
    except urllib.error.HTTPError as e:return e.code,None,time.time()-t
jar=CJ.CookieJar();op=R.build_opener(R.HTTPCookieProcessor(jar))
html=op.open(R.Request(U+'start.php',b'',H),timeout=20).read().decode()
m=re.search(r'const K=(\{.*?\})',html);print('eingerichtet',bool(m),'cookie sicher',[c.secure for c in jar])
if not m:print(re.sub('<[^>]+>',' ',html)[-600:]);raise SystemExit(1)
K=json.loads(m[1])
try:
    for f in('daten/schluessel.php','daten/stand.php'):
        try:b=R.urlopen(R.Request(U+f,headers=H),timeout=20).read().decode()
        except urllib.error.HTTPError as e:b=str(e.code)
        print(f,'geschuetzt',K['m'] not in b and K['r'] not in b,len(b))
    print('state',call({'do':'state','m':K['m'],'state':{'key':'k','open':False}})[0],'gast darf nicht',call({'do':'state','m':K['r'],'state':{}})[0])
    def gast(i):
        L=[];S=[]
        for k in range(12):
            s,d,t=call({'do':'poll','r':K['r'],'name':f'G{i}'});L.append(t);S.append(s)
            if k==3:S.append(call({'do':'answer','r':K['r'],'name':f'G{i}','key':'k','a':'0'})[0])
            time.sleep(2)
        return L,S
    with C.ThreadPoolExecutor(12) as p:E=list(p.map(gast,range(12)))
    L=sorted(t for l,_ in E for t in l);print('abrufe',len(L),'fehler',sum(s!=200 for _,S in E for s in S),'median ms',int(L[len(L)//2]*1000),'max ms',int(L[-1]*1000))
    d=call({'do':'poll','m':K['m']})[1];print('antworten',len(d['answers']['by']),'namen',len(d['names']))
finally:
    f=ftplib.FTP_TLS(os.environ['FTP_HOST'],timeout=60);f.login(os.environ['FTP_USER'],os.environ['FTP_PASSWORD']);f.prot_p();f.cwd(os.environ.get('FTP_DIR') or '.');f.cwd('silvester/daten')
    for n in('schluessel.php','stand.php'):f.delete(n)
    f.cwd('..');f.rmd('daten');print('Proberunde geloescht')
