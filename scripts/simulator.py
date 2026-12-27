"""Small load/smoke simulator. Requires: pip install requests"""
import concurrent.futures, json, os, random, threading, time, uuid
import requests
BASE=os.getenv('BASE_URL','http://localhost:8080')
NEAR={'lat':25.75,'lng':82.68}
actors=requests.post(BASE+'/api/eval/actors',json={'riders':100,'restaurants':1,'customers':300,'near':NEAR,'rider_capacity':2}).json()
restaurant=actors['restaurants'][0]; riders=actors['riders']; customers=actors['customers']
stop=threading.Event()
def ping(r):
    h={'Authorization':'Bearer '+r['token']}
    while not stop.is_set():
        requests.post(f"{BASE}/api/riders/{r['id']}/location",headers=h,json={'lat':NEAR['lat']+random.uniform(-.01,.01),'lng':NEAR['lng']+random.uniform(-.01,.01)},timeout=5)
        stop.wait(5)
threads=[threading.Thread(target=ping,args=(r,),daemon=True) for r in riders]
for t in threads:t.start()
def create(i):
    c=customers[i]
    h={'Authorization':'Bearer '+c['token'],'Idempotency-Key':str(uuid.uuid4())}
    return requests.post(BASE+'/api/orders',headers=h,json={'restaurant_id':restaurant['id'],'total':round(random.uniform(150,900),2),'lat':NEAR['lat']+random.uniform(-.02,.02),'lng':NEAR['lng']+random.uniform(-.02,.02)},timeout=10).json()
try:
    with concurrent.futures.ThreadPoolExecutor(max_workers=40) as ex:
        results=list(ex.map(create,range(200)))
    print('Created',len(results),'orders')
finally:
    stop.set()
