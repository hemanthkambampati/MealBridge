import json, time, urllib.request, urllib.error, http.cookiejar
BASE='http://127.0.0.1:8099'
class Client:
    def __init__(self):
        self.jar=http.cookiejar.CookieJar()
        self.op=urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))
    def call(self,method,path,body=None,ctype='application/json'):
        data=None if body is None else json.dumps(body).encode()
        req=urllib.request.Request(BASE+path,data=data,method=method,headers={'Content-Type':ctype} if method=='POST' else {})
        try:
            r=self.op.open(req); return r.status,json.loads(r.read() or b'null')
        except urllib.error.HTTPError as e:
            try: return e.code,json.loads(e.read())
            except Exception: return e.code,None
ok=True
def check(name,cond,extra=''):
    global ok
    print(('PASS ' if cond else 'FAIL ')+name+(' '+str(extra) if (extra and not cond) else ''))
    ok = ok and cond
now=int(time.time()*1000); H=3600_000
A=Client();B=Client();ADM=Client();ANON=Client()

# --- auth basics
s,r=ANON.call('GET','/api/state'); check('state when logged out is null',s==200 and r['state'] is None)
s,r=ANON.call('POST','/api/register',{'name':'x'}); check('register validates',s==400,r)
s,r=A.call('POST','/api/register',{'name':'Asha','email':'Asha@Test.com','phone':'111','area':'Centre','password':'secret1'}); check('register ok + logged in',s==200 and r['state']['me']['name']=='Asha',r)
s,r=ANON.call('POST','/api/register',{'name':'Dup','email':'asha@test.com','phone':'1','area':'x','password':'secret1'}); check('duplicate email (case-insens.) rejected',s==409,r)
s,r=B.call('POST','/api/register',{'name':'Ravi','email':'ravi@test.com','phone':'222','area':'Centre','password':'secret2'}); check('second user',s==200)
s,r=A.call('POST','/api/login',{'email':'asha@test.com','password':'wrong'}); check('bad password 401',s==401)
s,r=ADM.call('POST','/api/login',{'email':'admin@mealbridge.local','password':'AdminPass123'}); check('admin login',s==200 and r['state']['me']['role']=='admin',r)
s,r=ANON.call('POST','/api/login',{'email':'a','password':'b'},ctype='text/plain'); check('non-JSON POST rejected 415',s==415)

# --- profiles
s,r=A.call('POST','/api/donations',{}); check('donate without donor profile blocked',s==403,r)
s,r=A.call('POST','/api/profile',{'kind':'donor','type':'Hotel / Restaurant','name':'Saffron Leaf Hotel'}); check('donor profile saved',s==200 and r['state']['me']['profiles']['donor']['name']=='Saffron Leaf Hotel',r)
s,r=B.call('POST','/api/profile',{'kind':'receiver','type':'Individual','name':'Ravi'}); check('individual needs address',s==400,r)
s,r=B.call('POST','/api/profile',{'kind':'receiver','type':'Individual','name':'Ravi','extra':'12 Main St'}); check('receiver profile saved',s==200)
s,r=ADM.call('POST','/api/profile',{'kind':'donor','type':'Hotel / Restaurant','name':'x'}); check('admin cannot get profile',s==403)

# --- donations validation
good={'source':'Hotel','sourceName':'Saffron Leaf Hotel','name':'Veg biryani','type':'Veg','qty':12.5,'unit':'kg','prepared':now-H,'storage':'Hot-held above 60\u00b0C','deadline':now+3*H,'area':'Centre','address':'12 Temple Rd','packed':True}
def mod(**k): d=dict(good); d.update(k); return d
s,r=A.call('POST','/api/donations',mod(packed=False)); check('needs packed confirmation',s==400)
s,r=A.call('POST','/api/donations',mod(deadline=now-H)); check('deadline must be future',s==400)
s,r=A.call('POST','/api/donations',mod(prepared=now-20*H,deadline=now+H)); check('too old for hot storage rejected',s==400,r)
s,r=A.call('POST','/api/donations',mod(prepared=now-20*H,deadline=now+H,storage='Refrigerated below 5\u00b0C')); check('fridge storage allows older food',s==200,r)
s,r=A.call('POST','/api/donations',mod(qty=-1)); check('negative qty rejected',s==400)
s,r=A.call('POST','/api/donations',mod(unit='bags')); check('bad unit rejected',s==400)
s,r=A.call('POST','/api/donations',good); check('valid donation created',s==200,r)
d=[x for x in r['state']['donations'] if x['name']=='Veg biryani'][0]; did=d['id']
check('quantity keeps decimals + unit',d['qty']==12.5 and d['unit']=='kg',d)
check('new donation Available',d['status']=='Available')

# --- visibility / privacy
s,r=B.call('GET','/api/state'); st=r['state']
check('receiver sees available food',any(x['id']==did for x in st['donations']))
donor=[u for u in st['users'] if u['name']=='Asha'][0]
check('receiver cannot see donor email/phone',('email' not in donor) and ('phone' not in donor),donor)
s,r=A.call('GET','/api/state'); check('donor sees own food',any(x['id']==did for x in r['state']['donations']))
check('donor cannot see other users',all(u['id']==r['state']['me']['id'] for u in r['state']['users']),r['state']['users'])
s,r=ADM.call('GET','/api/state'); check('admin sees all users incl. email',any(u.get('email')=='ravi@test.com' for u in r['state']['users']))
s,r=A.call('POST',f'/api/donations/{did}/accept',{'contact':'x','pickupAt':now+H,'checklist':True}); check('donor cannot accept own food',s in (400,403),r)

# --- accept flow
s,r=B.call('POST',f'/api/donations/{did}/accept',{'contact':'Ravi','pickupAt':now+H,'checklist':False}); check('checklist required',s==400)
s,r=B.call('POST',f'/api/donations/{did}/accept',{'contact':'Ravi','pickupAt':now+5*H,'checklist':True}); check('pickup after deadline rejected',s==400)
s,r=B.call('POST',f'/api/donations/{did}/accept',{'contact':'','pickupAt':now+H,'checklist':True}); check('contact required',s==400)
s,r=B.call('POST',f'/api/donations/{did}/accept',{'contact':'Ravi','pickupAt':now+H,'checklist':True}); check('accept ok',s==200,r)
d=[x for x in r['state']['donations'] if x['id']==did][0]
check('status Accepted with receiver + contact',d['status']=='Accepted' and d.get('contact')=='Ravi' and 'ngoId' in d,d)
sA=A.call('GET','/api/state')[1]['state']; sB=B.call('GET','/api/state')[1]['state']
check('donor sees receiver phone after accept',any(u['name']=='Ravi' and u.get('phone')=='222' for u in sA['users']),sA['users'])
check('receiver sees donor phone after accept',any(u['name']=='Asha' and u.get('phone')=='111' for u in sB['users']),sB['users'])

# --- double accept (third person)
C=Client(); C.call('POST','/api/register',{'name':'Meena','email':'meena@test.com','phone':'3','area':'x','password':'secret3'})
C.call('POST','/api/profile',{'kind':'receiver','type':'NGO / organisation','name':'Seva Trust'})
s,r=C.call('POST',f'/api/donations/{did}/accept',{'contact':'M','pickupAt':now+H,'checklist':True}); check('second receiver cannot accept (409)',s==409,r)

# --- release and re-accept by someone else
s,r=C.call('POST',f'/api/donations/{did}/release',{}); check('other receiver cannot release',s==409)
s,r=B.call('POST',f'/api/donations/{did}/release',{}); check('receiver can release',s==200 and [x for x in r['state']['donations'] if x['id']==did][0]['status']=='Available')
sB=B.call('GET','/api/state')[1]['state']
check('phone hidden again after release',not any(u['name']=='Asha' and 'phone' in u for u in sB['users']),sB['users'])
s,r=C.call('POST',f'/api/donations/{did}/accept',{'contact':'M','pickupAt':now+H,'checklist':True}); check('now second receiver can accept',s==200,r)

# --- handover / received permissions
s,r=B.call('POST',f'/api/donations/{did}/received',{}); check('wrong receiver cannot confirm',s==409)
s,r=C.call('POST',f'/api/donations/{did}/handover',{}); check('receiver cannot mark handover',s==409)
s,r=A.call('POST',f'/api/donations/{did}/handover',{}); check('donor marks handed over',s==200 and [x for x in r['state']['donations'] if x['id']==did][0]['status']=='Picked Up')
s,r=C.call('POST',f'/api/donations/{did}/received',{}); check('receiver confirms received -> Completed',s==200 and [x for x in r['state']['donations'] if x['id']==did][0]['status']=='Completed',r)
sC=C.call('GET','/api/state')[1]['state']
check('phone hidden after completion',not any(u['name']=='Asha' and 'phone' in u for u in sC['users']),sC['users'])

# --- cancel
s,r=A.call('POST','/api/donations',mod(name='Rice')); rid=[x for x in r['state']['donations'] if x['name']=='Rice'][0]['id']
s,r=B.call('POST',f'/api/donations/{rid}/cancel',{}); check('only owner can cancel',s==409)
s,r=A.call('POST',f'/api/donations/{rid}/cancel',{}); check('owner cancels',s==200)

# --- admin
s,r=A.call('POST',f'/api/admin/donations/{rid}/dismiss',{}); check('non-admin blocked from admin API',s==403)
s,r=A.call('POST','/api/donations',mod(name='Dal')); did2=[x for x in r['state']['donations'] if x['name']=='Dal'][0]['id']
s,r=ADM.call('POST',f'/api/admin/donations/{did2}/remove',{}); check('admin removes donation',s==200 and [x for x in r['state']['donations'] if x['id']==did2][0]['status']=='Cancelled')
bid=[u for u in ADM.call('GET','/api/state')[1]['state']['users'] if u['email']=='ravi@test.com'][0]['id']
s,r=ADM.call('POST',f'/api/admin/users/{bid}/suspend',{}); check('admin suspends user',s==200)
s,r=B.call('GET','/api/state'); check('suspended user is logged out immediately',r['state'] is None)
s,r=ANON.call('POST','/api/login',{'email':'ravi@test.com','password':'secret2'}); check('suspended user cannot log in',s==403)
s,r=ADM.call('POST',f'/api/admin/users/{bid}/activate',{}); check('admin reactivates',s==200)
s,r=ADM.call('POST','/api/admin/users/1/suspend',{}); check('admin account cannot be suspended',s==404)

# --- logout and expiry
s,r=A.call('POST','/api/logout',{}); s2,r2=A.call('GET','/api/state'); check('logout ends session',r2['state'] is None)
# --- brute force throttle
T=Client()
for i in range(5): T.call('POST','/api/login',{'email':'asha@test.com','password':'nope'})
s,r=T.call('POST','/api/login',{'email':'asha@test.com','password':'secret1'}); check('login throttled after 5 failures (429)',s==429,r)
# --- static files and traversal
import urllib.request as u
try: print('index status',u.urlopen(BASE+'/').status)
except Exception as e: print('index',e)
try: u.urlopen(BASE+'/..%2f..%2fetc/passwd'); print('FAIL traversal served')
except urllib.error.HTTPError as e: check('path traversal blocked',e.code==404)
print('\nALL PASSED' if ok else '\nSOME FAILED')
