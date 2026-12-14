ALTER TABLE customers
    ADD COLUMN first_name VARCHAR(255),
    ADD COLUMN last_name VARCHAR(255);

-- Keep both application versions writable during the expand/backfill window.
CREATE FUNCTION sync_customer_names() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    full_changed BOOLEAN := FALSE;
    parts_changed BOOLEAN := FALSE;
    split_from_full BOOLEAN;
    separator_position INTEGER;
    composed_name TEXT;
BEGIN
    IF TG_OP = 'INSERT' THEN
        split_from_full := NEW.first_name IS NULL AND NEW.last_name IS NULL;
    ELSE
        full_changed := NEW.full_name IS DISTINCT FROM OLD.full_name;
        parts_changed := NEW.first_name IS DISTINCT FROM OLD.first_name
            OR NEW.last_name IS DISTINCT FROM OLD.last_name;
        split_from_full := NOT parts_changed
            AND (full_changed OR NEW.first_name IS NULL OR NEW.last_name IS NULL);
    END IF;

    IF split_from_full THEN
        IF NEW.full_name IS NULL THEN
            RAISE EXCEPTION 'customer full name is required' USING ERRCODE = '23514';
        END IF;
        separator_position := strpos(NEW.full_name, ' ');
        -- A trailing separator alone belongs to first_name, preserving exact text.
        IF separator_position > 0 AND separator_position < length(NEW.full_name) THEN
            NEW.first_name := substr(NEW.full_name, 1, separator_position - 1);
            NEW.last_name := substr(NEW.full_name, separator_position + 1);
        ELSE
            NEW.first_name := NEW.full_name;
            NEW.last_name := '';
        END IF;
    ELSE
        IF NEW.first_name IS NULL OR NEW.last_name IS NULL THEN
            RAISE EXCEPTION 'both customer name parts are required' USING ERRCODE = '23514';
        END IF;
        composed_name := NEW.first_name
            || CASE WHEN NEW.last_name = '' THEN '' ELSE ' ' || NEW.last_name END;
        IF ((TG_OP = 'INSERT' AND NEW.full_name IS NOT NULL) OR full_changed)
                AND NEW.full_name IS DISTINCT FROM composed_name THEN
            RAISE EXCEPTION 'customer name representations disagree' USING ERRCODE = '23514';
        END IF;
        NEW.full_name := composed_name;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER customer_names_dual_write
BEFORE INSERT OR UPDATE ON customers
FOR EACH ROW EXECUTE FUNCTION sync_customer_names();
