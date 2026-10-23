.headers off
.mode list
SELECT 'all_lines', count(*) FROM tb_play_line WHERE deleted = 0
UNION ALL SELECT 'all_lines_suffix_m3u8', count(*) FROM tb_play_line WHERE deleted = 0 AND lower(play_url) LIKE '%.m3u8%'
UNION ALL SELECT 'all_lines_suffix_progressive', count(*) FROM tb_play_line WHERE deleted = 0 AND (lower(play_url) LIKE '%.mp4%' OR lower(play_url) LIKE '%.mkv%' OR lower(play_url) LIKE '%.flv%' OR lower(play_url) LIKE '%.avi%' OR lower(play_url) LIKE '%.ts%' OR lower(play_url) LIKE '%.mov%')
UNION ALL SELECT 'live_videos', count(*) FROM tb_video WHERE deleted = 0 AND status = 1
UNION ALL SELECT 'progressive_lines_on_live_video', count(*) FROM tb_play_line l JOIN tb_video v ON v.id = l.video_id
  WHERE l.deleted = 0 AND v.deleted = 0 AND v.status = 1
    AND (lower(l.play_url) LIKE '%.mp4%' OR lower(l.play_url) LIKE '%.mkv%' OR lower(l.play_url) LIKE '%.flv%' OR lower(l.play_url) LIKE '%.avi%' OR lower(l.play_url) LIKE '%.ts%' OR lower(l.play_url) LIKE '%.mov%');
