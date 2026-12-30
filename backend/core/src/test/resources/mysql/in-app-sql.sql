CREATE TABLE product (id INT PRIMARY KEY, name VARCHAR(40), product_manager_name VARCHAR(40));
CREATE TABLE organization (id INT PRIMARY KEY, OrgName VARCHAR(40));
CREATE TABLE customer (id INT PRIMARY KEY, name VARCHAR(40), phone VARCHAR(20));
CREATE TABLE orders (id INT PRIMARY KEY, org_id INT, customer_id INT, freight DECIMAL(12,2), `order` INT);
CREATE TABLE order_line (id INT PRIMARY KEY, order_id INT, product_id INT, amount DECIMAL(12,2));
CREATE TABLE `产品` (id INT PRIMARY KEY, `产品名称` VARCHAR(40), `联系人` VARCHAR(40));
CREATE TABLE audit_entry (id INT PRIMARY KEY);

INSERT INTO product VALUES (1,'Lamp','Private Person'),(2,'Desk','Private Person');
INSERT INTO organization VALUES (1,'North plant'),(2,'South plant');
INSERT INTO customer VALUES (1,'Private Person','13800000000');
INSERT INTO orders VALUES (1,1,1,10.10,3),(2,1,1,20.20,1),(3,2,1,40.40,2);
INSERT INTO order_line VALUES (1,1,1,1.10),(2,1,2,2.20),(3,2,1,3.30),(4,3,1,4.40),(5,3,2,5.50);
INSERT INTO `产品` VALUES (1,'台灯','某人');
