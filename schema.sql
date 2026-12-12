-- MealBridge database for MySQL 8 (MariaDB also works).
-- Create the database once, then run this file:
--   CREATE DATABASE mealbridge CHARACTER SET utf8mb4;
--   USE mealbridge;
-- Times are stored as UTC epoch milliseconds (BIGINT).

CREATE TABLE IF NOT EXISTS users (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_role     VARCHAR(10)  NOT NULL DEFAULT 'user',      -- 'user' or 'admin'
  name          VARCHAR(100) NOT NULL,
  email         VARCHAR(150) NOT NULL,
  password_hash VARCHAR(255) NOT NULL,                     -- salted PBKDF2, never the plain password
  phone         VARCHAR(30)  NOT NULL,
  area          VARCHAR(100) NOT NULL,
  status        VARCHAR(12)  NOT NULL DEFAULT 'active',    -- 'active' or 'suspended'
  created_at    BIGINT       NOT NULL,
  CONSTRAINT uq_users_email UNIQUE (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- One person can have a donor profile, a receiver profile, or both.
CREATE TABLE IF NOT EXISTS user_profiles (
  user_id BIGINT      NOT NULL,
  kind    VARCHAR(10) NOT NULL,                            -- 'donor' or 'receiver'
  ptype   VARCHAR(40) NOT NULL,                            -- Hotel / Restaurant, Function / event, NGO / organisation, Individual
  pname   VARCHAR(120) NOT NULL,
  extra   VARCHAR(200) NOT NULL DEFAULT '',                -- registration number or home address
  PRIMARY KEY (user_id, kind),
  CONSTRAINT fk_profile_user FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS food_donations (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  donor_id    BIGINT        NOT NULL,
  source_type VARCHAR(30)   NOT NULL,                      -- Hotel, Restaurant, Function / event
  source_name VARCHAR(120)  NOT NULL,
  food_name   VARCHAR(150)  NOT NULL,
  food_kind   VARCHAR(10)   NOT NULL,                      -- Veg, Non-veg, Mixed
  quantity    DECIMAL(10,2) NOT NULL,
  qty_unit    VARCHAR(10)   NOT NULL,                      -- packets, plates, kg, litres
  prepared_at BIGINT        NOT NULL,
  storage     VARCHAR(40)   NOT NULL,
  deadline_at BIGINT        NOT NULL,                      -- pickup deadline
  area        VARCHAR(100)  NOT NULL,
  address     VARCHAR(200)  NOT NULL,
  status      VARCHAR(12)   NOT NULL DEFAULT 'Available',  -- Available, Accepted, Picked Up, Completed, Expired, Cancelled
  reviewed    SMALLINT      NOT NULL DEFAULT 0,            -- 1 once the admin has reviewed a flagged post
  created_at  BIGINT        NOT NULL,
  CONSTRAINT fk_don_donor FOREIGN KEY (donor_id) REFERENCES users(id),
  INDEX idx_don_status_deadline (status, deadline_at),
  INDEX idx_don_donor (donor_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- One row each time a receiver accepts (or later releases) a donation.
CREATE TABLE IF NOT EXISTS donation_requests (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  donation_id BIGINT      NOT NULL,
  receiver_id BIGINT      NOT NULL,
  status      VARCHAR(12) NOT NULL,                        -- Accepted, Released, Completed, Cancelled
  created_at  BIGINT      NOT NULL,
  CONSTRAINT fk_req_donation FOREIGN KEY (donation_id) REFERENCES food_donations(id),
  CONSTRAINT fk_req_receiver FOREIGN KEY (receiver_id) REFERENCES users(id),
  INDEX idx_req_receiver (receiver_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Pickup time and contact for the donation that is currently accepted.
CREATE TABLE IF NOT EXISTS pickup_details (
  donation_id    BIGINT       NOT NULL PRIMARY KEY,
  request_id     BIGINT       NOT NULL,
  contact        VARCHAR(100) NOT NULL,
  pickup_at      BIGINT       NOT NULL,
  handed_over_at BIGINT       NULL,
  completed_at   BIGINT       NULL,
  CONSTRAINT fk_pick_donation FOREIGN KEY (donation_id) REFERENCES food_donations(id),
  CONSTRAINT fk_pick_request  FOREIGN KEY (request_id)  REFERENCES donation_requests(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
