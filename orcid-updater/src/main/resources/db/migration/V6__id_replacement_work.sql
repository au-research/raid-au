-- A researcher who signs in to ORCID as a different iD from the one the minter typed has the
-- typed iD replaced on the invitation's RAiD. The work item's key is the invitation id.
ALTER TABLE work_item DROP CONSTRAINT work_item_kind;
ALTER TABLE work_item ADD CONSTRAINT work_item_kind CHECK (kind IN ('STATUS', 'RAID_SYNC', 'ID_REPLACEMENT'));
