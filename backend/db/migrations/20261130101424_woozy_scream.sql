CREATE TABLE `catalog_candidate_resolutions` (
	`proposal_id` text PRIMARY KEY NOT NULL,
	`catalog` text NOT NULL,
	`key` text NOT NULL,
	`proposed` text NOT NULL,
	`verdict` text NOT NULL,
	`resolved_at` text NOT NULL
);
--> statement-breakpoint
CREATE TABLE `catalog_candidate_samples` (
	`proposal_id` text NOT NULL,
	`user_id` text NOT NULL,
	`sample` text NOT NULL,
	PRIMARY KEY(`proposal_id`, `user_id`)
);
--> statement-breakpoint
CREATE TABLE `catalog_candidates` (
	`proposal_id` text NOT NULL,
	`user_id` text NOT NULL,
	`catalog` text NOT NULL,
	`key` text NOT NULL,
	`proposed` text NOT NULL,
	`mod_version` text NOT NULL,
	`first_seen` text NOT NULL,
	`last_seen` text NOT NULL,
	PRIMARY KEY(`proposal_id`, `user_id`)
);
--> statement-breakpoint
CREATE INDEX `catalog_candidates_by_user` ON `catalog_candidates` (`user_id`);--> statement-breakpoint
CREATE INDEX `catalog_candidates_by_last_seen` ON `catalog_candidates` (`last_seen`);