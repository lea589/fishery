-- 仅在新建的演练库执行，返回非空行即存在不一致。
SELECT '航次状态' AS problem WHERE
    (SELECT COUNT(*) FROM voyage WHERE state='CLOSED')<>1 OR
    (SELECT COUNT(*) FROM voyage WHERE state='PENDING')<>1
UNION ALL SELECT '首次命中规则与依据' WHERE
    (SELECT COUNT(*) FROM audit_hit h JOIN rule_version r ON h.rule_id=r.id JOIN chunk c ON r.chunk_id=c.id
       WHERE h.audit_id=(SELECT MIN(id) FROM audit_run WHERE stage='SUBMIT')
       AND h.outcome='HIT' AND r.code IN ('R-001','R-003'))<>2
UNION ALL SELECT '审批与实际出港' WHERE
    (SELECT COUNT(*) FROM voyage_event WHERE action='APPROVE' AND new_state='APPROVED')<>2 OR
    (SELECT COUNT(*) FROM voyage_event WHERE action='DEPART' AND new_state='CORRECTION')<>1 OR
    (SELECT COUNT(*) FROM voyage_event WHERE action='DEPART' AND new_state='AT_SEA')<>1 OR
    (SELECT COUNT(DISTINCT crew_id) FROM voyage_crew)<>5
UNION ALL SELECT '轨迹与告警去重' WHERE
    (SELECT COUNT(*) FROM track_point)<>5 OR
    (SELECT COUNT(*) FROM alert WHERE kind='BAN')<>2 OR
    (SELECT COUNT(*) FROM alert WHERE kind='BOUNDARY')<>1 OR
    (SELECT COUNT(*) FROM alert WHERE status='OPEN')<>2
UNION ALL SELECT '应急、违规与计分' WHERE
    (SELECT COUNT(*) FROM incident i JOIN alert a ON i.alert_id=a.id JOIN violation v ON v.alert_id=a.id
     JOIN score_log s ON s.violation_id=v.id
     WHERE a.status='CLOSED' AND i.status='ARCHIVED' AND i.responded_at IS NOT NULL AND s.delta=3)<>1 OR
    (SELECT COUNT(*) FROM score_log)<>1
UNION ALL SELECT '整改历史材料' WHERE
    (SELECT COUNT(DISTINCT f.sha256) FROM rectification r JOIN rect_step s ON r.id=s.task_id
     JOIN attachment f ON f.id=s.file_id WHERE r.status='CLOSED' AND s.action='SUBMIT')<>2
UNION ALL SELECT '导出文件与摘要' WHERE
    (SELECT COUNT(DISTINCT j.kind) FROM export_job j JOIN attachment a ON j.file_id=a.id
     JOIN report_document d ON a.id=d.attachment_id WHERE j.status='DONE' AND a.sha256=SHA2(d.content,256)
     AND j.kind IN ('VOYAGE','ALERT','PENALTY','PASS'))<>4;
