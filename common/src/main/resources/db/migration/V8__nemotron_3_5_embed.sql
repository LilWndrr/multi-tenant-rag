-- OpenRouter retired nvidia/nemotron-3-embed-1b:free on 2026-11-23 (HTTP 410), which stopped query embedding, so chat
-- and ingestion failed. nvidia/nemotron-3.5-embed-1b:free returns the same vectors for the same text (cosine 1.000 on
-- stored chunks of both profiles, docs/decisions.md, Gate 3), so the stored vectors are kept and only retagged.
-- Same index name, now for the new model's rows.
drop index chunk_embeddings_nemotron_hnsw;

update chunk_embeddings
set model = 'nvidia/nemotron-3.5-embed-1b:free'
where model = 'nvidia/nemotron-3-embed-1b:free';

create index chunk_embeddings_nemotron_hnsw on chunk_embeddings
    using hnsw ((embedding::halfvec(2048)) halfvec_cosine_ops)
    where model = 'nvidia/nemotron-3.5-embed-1b:free';
