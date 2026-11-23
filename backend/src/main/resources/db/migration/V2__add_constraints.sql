ALTER TABLE public.products
    ADD CONSTRAINT ck_products_price_nonnegative CHECK (price >= 0),
    ADD CONSTRAINT ck_products_stock_nonnegative CHECK (stock >= 0);

ALTER TABLE public.product_images
    ADD CONSTRAINT ck_product_images_position_nonnegative CHECK (position >= 0);

ALTER TABLE public.accounts
    ADD CONSTRAINT ck_accounts_role CHECK (role IN ('ADMIN', 'CUSTOMER'));
