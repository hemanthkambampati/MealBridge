import sys,time,threading
sys.path.insert(0,'test')
import importlib.util
src=open('test/api_test.py').read().split('# --- auth basics')[0]
exec(src)
now=int(time.time()*1000);H=3600_000
D=Client();D.call('POST','/api/register',{'name':'Donor','email':'race-d@t.com','phone':'1','area':'x','password':'secret1'})
D.call('POST','/api/profile',{'kind':'donor','type':'Hotel / Restaurant','name':'Race Hotel'})
s,r=D.call('POST','/api/donations',{'source':'Hotel','sourceName':'Race Hotel','name':'Race food','type':'Veg','qty':10,'unit':'packets','prepared':now-H,'storage':'Hot-held above 60\u00b0C','deadline':now+3*H,'area':'x','address':'y','packed':True})
did=[x for x in r['state']['donations'] if x['name']=='Race food'][0]['id']
clients=[]
for i in range(8):
    c=Client();c.call('POST','/api/register',{'name':f'R{i}','email':f'race{i}@t.com','phone':'1','area':'x','password':'secret1'})
    c.call('POST','/api/profile',{'kind':'receiver','type':'NGO / organisation','name':f'NGO {i}'});clients.append(c)
res=[];bar=threading.Barrier(8)
def go(c):
    bar.wait(); s,r=c.call('POST',f'/api/donations/{did}/accept',{'contact':'c','pickupAt':now+H,'checklist':True}); res.append(s)
ts=[threading.Thread(target=go,args=(c,)) for c in clients]
[t.start() for t in ts];[t.join() for t in ts]
print('statuses:',sorted(res)); print('RACE OK: exactly one winner' if res.count(200)==1 and res.count(409)==7 else 'RACE FAILED')
