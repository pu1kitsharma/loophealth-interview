INSERT INTO customers (id, name, prior_refund_count) VALUES
    ('C1', 'Asha', 0), ('C2', 'Rohan', 3), ('C3', 'Meera', 0);

INSERT INTO orders (id, customer_id, status, promised_at, delivered_at, delivery_fee_paise) VALUES
    ('O101','C1','DELIVERED','2026-12-17 19:00+05:30','2026-12-17 19:10+05:30',4000),
    ('O102','C1','DELIVERED','2026-12-17 13:00+05:30','2026-12-17 13:50+05:30',5000),
    ('O103','C1','DELIVERED','2026-12-14 13:00+05:30','2026-12-14 12:55+05:30',4000),
    ('O201','C2','DELIVERED','2026-12-17 18:00+05:30','2026-12-17 18:05+05:30',4000),
    ('O301','C3','OUT_FOR_DELIVERY','2026-12-17 19:45+05:30',NULL,3000);

INSERT INTO order_items (order_id, line_id, name, price_paise) VALUES
    ('O101',1,'Paneer Roll',18000), ('O101',2,'Cold Coffee',12000),
    ('O102',1,'Veg Biryani',26000), ('O102',2,'Party Platter',90000),
    ('O103',1,'Masala Dosa',15000),
    ('O201',1,'Burger',22000), ('O201',2,'Fries',11000),
    ('O301',1,'Margherita Pizza',45000);
