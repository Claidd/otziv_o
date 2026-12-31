-- A walk can be deferred independently of its publication. NULL retains the rolling lookahead.
ALTER TABLE reviews ADD COLUMN review_walk_available_from DATE NULL;
