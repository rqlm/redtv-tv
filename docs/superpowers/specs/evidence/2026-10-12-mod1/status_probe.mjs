import { DatabaseSync } from 'node:sqlite';
const db = new DatabaseSync('C:/Users/Administrator/Documents/Qoder/2026-09-19/ae672c2c/redtv-tv/app/src/main/assets/redtv.db', { readOnly: true });
const q = (sql) => db.prepare(sql).get();
console.log('total        :', JSON.stringify(q("SELECT COUNT(*) c FROM tb_video")));
console.log('alive(1,/0)  :', JSON.stringify(q("SELECT COUNT(*) c FROM tb_video WHERE status=1 AND deleted=0")));
console.log('deleted=1    :', JSON.stringify(q("SELECT COUNT(*) c FROM tb_video WHERE deleted=1")));
console.log('status=0,del0:', JSON.stringify(q("SELECT COUNT(*) c FROM tb_video WHERE status=0 AND deleted=0")));
console.log('status=0,del1:', JSON.stringify(q("SELECT COUNT(*) c FROM tb_video WHERE status=0 AND deleted=1")));
console.log('cols:', JSON.stringify(q("SELECT sql FROM sqlite_master WHERE name='tb_video'").sql, null, 0).slice(0, 1200));
