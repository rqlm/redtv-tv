SELECT 'TOTAL=' || count(*) FROM tb_video;
SELECT 'ALIVE=' || count(*) FROM tb_video WHERE deleted=0;
SELECT 'TOMB=' || count(*) FROM tb_video WHERE deleted=1;
SELECT 'CS_ROWS=' || count(*) FROM tb_video WHERE title LIKE '%' || CAST(x'E7A9BFE4B9A6' AS TEXT) || '%';
SELECT 'CS|' || id || '|deleted=' || deleted || '|status=' || status FROM tb_video WHERE title LIKE '%' || CAST(x'E7A9BFE4B9A6' AS TEXT) || '%';
SELECT 'DBVER=' || (SELECT value FROM pragma_user_version);
SELECT 'PROG=' || count(*) FROM tb_watch_progress;
