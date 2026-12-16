#!/usr/bin/env python3
# 小布记忆导出助手 —— 由解密后的明文 SQLite 库生成 JSON / CSV / Markdown 与媒体文件
import os, sys, json, sqlite3, shutil, csv, datetime

SRC = os.environ.get('XB_SRC', '/work/memory-export/plain/ai_memory_plain.db')
APP_FILES = os.environ.get('XB_APP_FILES', '/data/data/com.oplus.aimemory/files')
OUT = os.environ.get('XB_OUT', '/sdcard/Documents/小布记忆导出')
WITH_MEDIA = os.environ.get('XB_WITH_MEDIA', '1') == '1'

os.makedirs(OUT, exist_ok=True)
con = sqlite3.connect(SRC); con.row_factory = sqlite3.Row
def rows(sql, args=()): return [dict(r) for r in con.execute(sql, args)]
def ts(ms):
    if not ms: return None
    try: return datetime.datetime.fromtimestamp(ms/1000, datetime.timezone(datetime.timedelta(hours=8))).strftime('%Y-%m-%d %H:%M:%S')
    except Exception: return None
def jload(s):
    if not s: return None
    try: return json.loads(s)
    except Exception: return s

def copy_media():
    if not WITH_MEDIA: return
    for sub in ('DataCenter', 'Attachment'):
        src = os.path.join(APP_FILES, sub); dst = os.path.join(OUT, 'media', sub)
        if not os.path.isdir(src): continue
        os.makedirs(dst, exist_ok=True)
        for f in os.listdir(src):
            if f.startswith('.'): continue
            sp, dp = os.path.join(src, f), os.path.join(dst, f)
            try:
                if not os.path.exists(dp) or os.path.getsize(dp) != os.path.getsize(sp):
                    shutil.copy2(sp, dp)
            except Exception as e:
                print(f'[警告] 复制 {sp} 失败: {e}', file=sys.stderr)

copy_media()

collections = rows("select * from collections where deleted=0 order by created_time")
labels = {r['label_id']: r for r in rows("select * from labels")}
coll_mem = {}
for r in rows("select * from collection_memory_cross_ref where deleted=0"):
    coll_mem.setdefault(r['memory_id'], []).append(r['collection_id'])
mem_labels = {}
for r in rows("select * from memory_label_cross_ref where `delete`=0"):
    mem_labels.setdefault(r['memory_id'], []).append(r['label_id'])
atts = {}
for r in rows("select * from attachments"):
    p = r.get('path') or ''
    fn = os.path.basename(p)
    sub = 'Attachment' if '/Attachment/' in p else ('DataCenter' if '/DataCenter/' in p else None)
    local = f'media/{sub}/{fn}' if sub and os.path.exists(os.path.join(OUT, 'media', sub, fn)) else None
    r['local_file'] = local
    del r['path']
    atts.setdefault(r['associate_memory_id'], []).append(r)
addrs = {}
for r in rows("select * from memory_address"):
    addrs.setdefault(r['memory_id'], []).append(r)
ents = {}
for r in rows("select * from entities"):
    ents.setdefault(r['associate_memory_id'], []).append(r)
bills_by_mem = {}
for r in rows("select * from bills"):
    if r.get('status') in (0, None): bills_by_mem.setdefault(r['associate_memory_id'], []).append(r)
todos_by_mem = {}
for r in rows("select * from schedule_todos"):
    todos_by_mem.setdefault(r['associate_memory_id'], []).append(r)
pickup_by_mem = {}
for r in rows("select * from pickup_codes"):
    pickup_by_mem.setdefault(r['associate_memory_id'], []).append(r)
coll_by_id = {c['collection_id']: c for c in collections}

memories = []
for m in rows("select * from memories where deleted=0 order by created_time desc"):
    ab = jload(m.get('data_abstract')) or {}
    if not isinstance(ab, dict): ab = {}
    scr = m.get('screenshot') or ''
    scr_fn = scr.split('/')[-1] if scr else None
    scr_local = f'media/DataCenter/{scr_fn}' if scr_fn and os.path.exists(os.path.join(OUT, 'media/DataCenter', scr_fn)) else None
    cids = coll_mem.get(m['memory_id'], [])
    lids = mem_labels.get(m['memory_id'], [])
    item = {
        'memory_id': m['memory_id'],
        'created_time': ts(m['created_time']), 'created_ts': m['created_time'],
        'app_name': m.get('app_name'), 'package_name': m.get('package_name'),
        'scene_name': m.get('scene_name'), 'data_source': m.get('data_source'),
        'summary': ab.get('summary'), 'keywords': ab.get('keywords'), 'highlight_infos': ab.get('highlightInfos'),
        'data_text': m.get('data_text'), 'data_text_cleanup': m.get('data_text_cleanup'),
        'notes': m.get('notes'), 'deeplink': m.get('deeplink'),
        'screenshot_local': scr_local, 'screenshot_file_md5': m.get('screenshot_file_md5'),
        'attachments': atts.get(m['memory_id'], []),
        'labels': [labels[i]['label_name'] for i in lids if i in labels],
        'collections': [coll_by_id[c]['collection_name'] for c in cids if c in coll_by_id],
        'collection_ids': cids,
        'addresses': addrs.get(m['memory_id'], []),
        'entities': [{'type': e['type'], 'content': e['content'], 'poi': e['poi']} for e in ents.get(m['memory_id'], [])],
        'bills': bills_by_mem.get(m['memory_id'], []),
        'todos': todos_by_mem.get(m['memory_id'], []),
        'pickup_codes': pickup_by_mem.get(m['memory_id'], []),
        'card_info': jload(m.get('card_info')),
    }
    memories.append(item)

collections_out = []
for c in collections:
    mids = [r['memory_id'] for r in rows("select memory_id from collection_memory_cross_ref where collection_id=? and deleted=0", (c['collection_id'],))]
    collections_out.append({
        'collection_id': c['collection_id'], 'name': c['collection_name'], 'description': c.get('collection_description'),
        'summary': c.get('collection_summary'), 'ai_summary': c.get('collection_ai_summary'),
        'created_time': ts(c['created_time']), 'updated_time': ts(c['update_time']),
        'memory_count': len(mids), 'memory_ids': mids, 'labels': c.get('a2_labels'),
    })

bills = rows("select * from bills order by transaction_time desc")
for b in bills:
    b['transaction_time_str'] = ts(b['transaction_time']); b['create_time_str'] = ts(b['create_time'])
billcats = {r['category_id']: r['content'] for r in rows("select * from bill_category")}
for b in bills:
    b['category_name'] = billcats.get(b.get('category')) or b.get('category')
todos = rows("select * from schedule_todos order by start_time desc")
closeup = rows("select * from insight_record")
pickups = rows("select * from pickup_codes")

def dump(name, obj):
    with open(os.path.join(OUT, name), 'w', encoding='utf-8') as f:
        json.dump(obj, f, ensure_ascii=False, indent=2)

dump('memories.json', memories); dump('collections.json', collections_out)
dump('bills.json', bills); dump('schedule_todos.json', todos)
dump('pickup_codes.json', pickups); dump('labels.json', list(labels.values()))
dump('entities.json', rows("select * from entities")); dump('memory_address.json', rows("select * from memory_address"))
dump('attachments.json', [a for v in atts.values() for a in v]); dump('insight_record.json', closeup)

with open(os.path.join(OUT, 'bills.csv'), 'w', newline='', encoding='utf-8-sig') as f:
    cols = ['bill_id','transaction_time_str','amount','transaction_type','category_name','merchant_name','product_name','payment_source','payment_method','transaction_status','remarks','associate_memory_id']
    w = csv.DictWriter(f, fieldnames=cols, extrasaction='ignore'); w.writeheader()
    for b in bills: w.writerow({c: (ts(b['transaction_time']) if c=='transaction_time_str' else b.get(c)) for c in cols})

with open(os.path.join(OUT, 'memories.csv'), 'w', newline='', encoding='utf-8-sig') as f:
    cols = ['memory_id','created_time','app_name','summary','keywords','collections','labels','data_text']
    w = csv.DictWriter(f, fieldnames=cols, extrasaction='ignore'); w.writeheader()
    for m in memories:
        w.writerow({'memory_id': m['memory_id'],'created_time': m['created_time'],'app_name': m['app_name'],
                    'summary': (m['summary'] or '').replace('\n',' '),'keywords': ' / '.join(m['keywords'] or []),
                    'collections': ' / '.join(m['collections']),'labels': ' / '.join(m['labels']),
                    'data_text': (m['data_text'] or '')[:500]})

now = datetime.datetime.now()
md = ['# 小布记忆导出', '', f'导出时间：{now.strftime("%Y-%m-%d %H:%M")}', '',
      f'- 有效记忆：{len(memories)} 条', f'- 合集：{len(collections_out)} 个', f'- 账单：{len(bills)} 条', f'- 待办/日程：{len(todos)} 条', '']
md += ['## 合集', '']
for c in collections_out:
    md.append(f'### {c["name"] or "（未命名合集）"}（{c["memory_count"]} 条）')
    if c.get('description'): md.append(f'> {c["description"]}')
    if c.get('summary'): md.append(''); md.append(c['summary'].strip()[:500])
    md.append('')
by_coll = {}
for m in memories:
    for cid in m['collection_ids'] or []:
        by_coll.setdefault(cid, []).append(m)
for c in collections_out:
    items = by_coll.get(c['collection_id'], [])
    if not items: continue
    md.append(f'### 合集内容：{c["name"] or "（未命名合集）"}')
    for m in items:
        md.append(f'- **{m["created_time"]}** [{m["app_name"] or ""}] {(m["summary"] or m["data_text"] or "").strip()[:400]}')
        if m['screenshot_local']: md.append(f'  - 截图：`{m["screenshot_local"]}`')
    md.append('')
md += ['## 全部记忆（按时间倒序）', '']
for m in memories:
    md.append(f'### {m["created_time"]} · {m["app_name"] or "未知来源"}')
    if m['collections']: md.append(f'- 合集：{"、".join(m["collections"])}')
    if m['labels']: md.append(f'- 标签：{"、".join(m["labels"])}')
    if m['summary']: md.append(f'- 摘要：{m["summary"].strip()}')
    if m['keywords']: md.append(f'- 关键词：{"、".join(m["keywords"])}')
    if m['screenshot_local']: md.append(f'- 截图：`{m["screenshot_local"]}`')
    for a in m['attachments']:
        if a.get('local_file'): md.append(f'- 附件：`{a["local_file"]}`')
    if m['data_text']: md.append(f'- 原文：{m["data_text"].strip()[:600]}')
    md.append('')
with open(os.path.join(OUT, 'memories.md'), 'w', encoding='utf-8') as f:
    f.write('\n'.join(md))

print(f'记忆 {len(memories)} 条 · 合集 {len(collections_out)} 个 · 账单 {len(bills)} 条 · 待办 {len(todos)} 条 · 取件码 {len(pickups)} 条')
