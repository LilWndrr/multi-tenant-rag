-- Both profiles move to perplexity/pplx-embed-v1-0.6b, 1024 dimensions (docs/decisions.md, Task 32): the free Nemotron
-- model's provider began refusing about 3% of the Kubernetes chunks ("content safety screening"), which failed the
-- upload of about a third of those pages. The stored Nemotron vectors can't be compared with the new model's, so
-- scripts/reembed.sh embeds every chunk again and deletes them; until then retrieval answers from full-text search.
drop index chunk_embeddings_nemotron_hnsw;

create index chunk_embeddings_pplx_hnsw on chunk_embeddings
    using hnsw ((embedding::halfvec(1024)) halfvec_cosine_ops)
    where model = 'perplexity/pplx-embed-v1-0.6b';
