-- Deploy readers/writers of first_name/last_name before applying this contract.
DROP TRIGGER customer_names_dual_write ON customers;
DROP FUNCTION sync_customer_names();

ALTER TABLE customers
    DROP CONSTRAINT uk_customers_identity,
    DROP COLUMN full_name;
