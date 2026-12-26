-- Use a newer copy of this recovery record independently of the main database dump.
-- Export only immutable account IDs and the labels that must remain unavailable.
-- A recent deletion survives physical account removal for longer than backup retention.
-- Include active mail names too. An old snapshot may predate the first activation.
-- COPY outputs only canonical labels, UUIDs and fixed categories as tab-separated text.
-- The backup command encrypts this stream separately before it ever leaves the host.
COPY (
    SELECT 'DELETE' AS kind, owner_id AS identity, NULL::text AS label FROM platform.deletions
    UNION ALL
    SELECT status,id,handle FROM platform.handles WHERE status<>'ACTIVE'
    UNION ALL
    SELECT 'MAIL',id,handle FROM platform.handles WHERE mail_used
    UNION ALL
    -- Only IDs still permitted by this more recent snapshot can be restored.
    SELECT 'PHOTO',id,NULL::text FROM platform.media
    UNION ALL
    -- Replacing or removing a snapshot retires its ID even if the website survives.
    SELECT 'PUBLISHED',id,NULL::text FROM platform.publications
) TO STDOUT;
