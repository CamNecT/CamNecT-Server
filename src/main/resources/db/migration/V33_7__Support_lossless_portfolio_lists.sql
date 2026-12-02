ALTER TABLE portfolio_project
    MODIFY assigned_role VARCHAR(1024) NOT NULL,
    MODIFY tech_stack VARCHAR(4096) NOT NULL;

-- Escape historical CSV values beginning with the reserved marker before new writers start.
UPDATE portfolio_project SET assigned_role = CONCAT('~pl:l:', assigned_role)
WHERE BINARY LEFT(assigned_role, 4) = '~pl:';
UPDATE portfolio_project SET tech_stack = CONCAT('~pl:l:', tech_stack)
WHERE BINARY LEFT(tech_stack, 4) = '~pl:';
