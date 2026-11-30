CREATE TABLE `catalog_candidate_samples` (
	`catalog` text NOT NULL,
	`key` text NOT NULL,
	`proposed` text NOT NULL,
	`user_id` text NOT NULL,
	`sample` text NOT NULL,
	PRIMARY KEY(`catalog`, `key`, `proposed`, `user_id`)
);
--> statement-breakpoint
CREATE TABLE `catalog_candidates` (
	`catalog` text NOT NULL,
	`key` text NOT NULL,
	`proposed` text NOT NULL,
	`user_id` text NOT NULL,
	`mod_version` text NOT NULL,
	`first_seen` text NOT NULL,
	`last_seen` text NOT NULL,
	PRIMARY KEY(`catalog`, `key`, `proposed`, `user_id`)
);
--> statement-breakpoint
CREATE INDEX `catalog_candidates_by_user` ON `catalog_candidates` (`user_id`);