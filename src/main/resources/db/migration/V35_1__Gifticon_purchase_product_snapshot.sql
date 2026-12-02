ALTER TABLE gifticon_purchases
    ADD COLUMN ordered_vendor_product_code VARCHAR(100) NULL,
    ADD COLUMN ordered_brand_name VARCHAR(100) NULL,
    ADD COLUMN ordered_product_name VARCHAR(200) NULL,
    ADD COLUMN ordered_image_url VARCHAR(500) NULL;
