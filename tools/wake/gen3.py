import sys,re,pickle,random,numpy as np,glob
part=int(sys.argv[1]); random.seed(10+part)
import sherpa_onnx as s
def tts(m):
    d='vits-piper-'+m; return s.OfflineTts(s.OfflineTtsConfig(model=s.OfflineTtsModelConfig(vits=s.OfflineTtsVitsModelConfig(model=f'{d}/{m}.onnx',tokens=f'{d}/tokens.txt',data_dir=f'{d}/espeak-ng-data',noise_scale=random.choice([.5,.667,.85]),noise_scale_w=random.choice([.6,.8,1.0])),num_threads=1)))
def rs(x,r):
    n=int(len(x)*16000/r); return np.interp(np.linspace(0,len(x)-1,n),np.arange(len(x)),x)
def say(t,x,i,sp):
    a=t.generate(x,sid=i,speed=sp); y=rs(np.array(a.samples),a.sample_rate); 
    e=np.nonzero(np.abs(y)>.015*np.abs(y).max())[0]; y=y[max(0,e[0]-800):e[-1]+800]; return (y*30000/max(1e-3,np.abs(y).max())).astype('i2')
txt=open('/home/claude/src58/Mark-LVIII-main/readme.md',encoding='utf8').read()
ens=[q.strip() for q in re.split(r'[.!?:;|\n]',re.sub(r'[`*_#>\[\]()"]',' ',txt)) if 25<len(q)<90 and 'arvis' not in q.lower() and re.fullmatch(r"[A-Za-z ,'\-—]+",q.strip())]
hard_en="jar|service|Travis|Charles|garage|jargon|Jarred|harvest|nervous|Harvard|marvelous|starfish|surface|office|Java|charge|purpose|artist|harness|larvae|Davis|Elvis|just this|jobs|chart is|art is|carve it|far away".split('|')
uz="bugun ob havo juda yahshi|bu jarayon ko'p vaqt oladi|unga jarima solindi|servis markazi yopiq ekan|darvoza oldida kutib turaman|harbiy hizmatga ketdi|javobini ertaga aytaman|barvaqt turish foydali|jarohat olgan odamga yordam ber|narvon tayyor bo'ldi|onam bozordan non oldi|bolalar maktabdan keldi|mashina tezda to'htadi|kitobni stol ustiga qo'y|men ertaga Toshkentga boraman|suv ichib oldim rahmat|telefonim quvvati tugadi|choy damlab beraman|jamiyat hayoti o'zgaryapti|jahon chempionati boshlandi|garmon tizimi|charvak ko'li|charviy ota|sarvinoz keldi|marvarid taqinchoq|javlon va jasur o'ynayapti|jarangli ovoz|jar yoqasida turma|nega bunday qilding|qayerda ko'rishamiz aka".split('|')
kk="бүгін ауа райы өте жақсы|жарыс ертең басталады|жарайды рахмет|сервис орталығы жабық|нарық бағасы көтерілді|жарнама көп|жаңа үй сатып алдым|балалар ойнап жүр|дүкеннен нан алып кел|қазір уақыт жоқ|мен жұмысқа барамын|кешке шай ішеміз|бізге қонақ келді|кітап оқып отырмын|жарық көше|жауап бердім|арвич деген сөз|дәрігер келді|барлығы дайын болды|автобус кешікті".split('|')
tr="bugün hava çok güzel|servis çok iyiydi|yarın erken kalkacağım|carı hesap açtım|garson geldi|çarşıya gidiyorum|cerrah hastaneye geldi|harvard mezunu|kitabı masaya koy|telefonum nerede|çocuklar oynuyor|seni sonra ararım|darvin teorisi|canım çok sıkıldı|ceviz ağacı|cahil insan".split('|')
ru="сегодня хорошая погода|сервис работает хорошо|чартер задержали|джаз играл весь вечер|я приду завтра утром|джинсы купил на рынке|дарвин был учёным|нарвись на проблемы|марвел это студия|пожалуйста подожди минуту|дай мне стакан воды|жарить картошку|чай уже готов|завис компьютер|авария на дороге|где мой телефон".split('|')
P=[];N=[]
def add(L,t,lang,spk,x,i): 
    try: L.append((lang,spk,x,say(t,x,i,random.uniform(.8,1.3))))
    except Exception as e: pass
if part==0:
    t=tts('en_US-libritts_r-medium')
    for i in range(904):
        for x in random.sample(["Jarvis.","Jarvis!","Jarvis?","Jarvis,","Hey Jarvis."],2): add(P,t,'en',i,x,i)
        add(N,t,'en',i,random.choice(ens),i)
        if i%2: add(N,t,'en',i,' '.join(random.sample(hard_en,4))+'.',i)
else:
    V=[('kk','kk_KZ-issai-high',6),('kk','kk_KZ-iseke-x_low',1),('kk','kk_KZ-raya-x_low',1),('tr','tr_TR-fahrettin-medium',1),('tr','tr_TR-dfki-medium',1),('tr','tr_TR-fettah-medium',1),('ru','ru_RU-irina-medium',1),('ru','ru_RU-dmitri-medium',1),('ru','ru_RU-ruslan-medium',1)]
    pos=dict(kk=["Джарвис.","Жарвис.","Джарвис!","Джарвіс.","Джаарвис."],tr=["Carvis.","Carvis!","Cārvis.","Carvıs."],ru=["Джарвис.","Джарвис!","Джарвис?"])
    for l,m,n in V:
        try: ts=[tts(m) for _ in range(3)]
        except Exception as e: print(m,e); continue
        for i in range(n):
            for k in range(60 if n>1 else 110): add(P,ts[k%3],l,m+str(i),random.choice(pos[l]),i)
            L=dict(kk=kk,tr=tr+uz*2,ru=ru)[l]
            for k in range(70 if n>1 else 130): add(N,ts[k%3],l,m+str(i),' '.join(random.sample(L,random.choice([1,2])))+'.',i)
pickle.dump((P,N),open(f'g{part}.pkl','wb')); print(part,len(P),len(N),sum(len(x[3]) for x in N)/960000)
