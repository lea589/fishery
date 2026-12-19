SET NAMES utf8mb4;
-- Shared, immutable benchmark. Personal runs retain their original owner and lifecycle.
CREATE TABLE IF NOT EXISTS evaluation_reference (
  id BIGINT NOT NULL PRIMARY KEY,
  title VARCHAR(96) NOT NULL,
  region VARCHAR(48) NOT NULL,
  total INT NOT NULL,
  measured_on DATE NOT NULL,
  detail JSON NOT NULL,
  CHECK (id > 0 AND total > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
