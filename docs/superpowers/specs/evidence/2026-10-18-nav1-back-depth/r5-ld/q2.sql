SELECT 'TOTAL='||COUNT(*) FROM tb_video;
SELECT 'ALIVE='||COUNT(*) FROM tb_video WHERE deleted=0;
SELECT 'TOMB='||COUNT(*) FROM tb_video WHERE deleted=1;
SELECT 'CS_ROWS='||COUNT(*) FROM tb_video WHERE title LIKE '%穿书%';
SELECT 'CS_MS4='||COUNT(*) FROM tb_video WHERE title LIKE '%囤货%';
SELECT 'PROG='||COUNT(*) FROM tb_watch_progress;
SELECT 'ROOMVER='||(SELECT value FROM room_master_table WHERE id=1);
