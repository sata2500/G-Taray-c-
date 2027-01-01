package com.gtarayici.browser.data

/** Şema v1 → v2: profiller eklenir, geçmiş ve yer imleri profile bağlanır. */
internal val MIGRATION_1_2_SQL = listOf(
    "CREATE TABLE IF NOT EXISTS `profiles` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `colorIndex` INTEGER NOT NULL, " +
        "`contextId` TEXT, `locked` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",

    "CREATE TABLE IF NOT EXISTS `history_new` (`profileId` TEXT NOT NULL, `url` TEXT NOT NULL, `title` TEXT NOT NULL, " +
        "`lastVisited` INTEGER NOT NULL, `visitCount` INTEGER NOT NULL, PRIMARY KEY(`profileId`, `url`))",
    "INSERT INTO `history_new` (`profileId`, `url`, `title`, `lastVisited`, `visitCount`) " +
        "SELECT '$DEFAULT_PROFILE_ID', `url`, `title`, `lastVisited`, `visitCount` FROM `history`",
    "DROP TABLE `history`",
    "ALTER TABLE `history_new` RENAME TO `history`",
    "CREATE INDEX IF NOT EXISTS `index_history_lastVisited` ON `history` (`lastVisited`)",

    "CREATE TABLE IF NOT EXISTS `bookmarks_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `profileId` TEXT NOT NULL, " +
        "`url` TEXT NOT NULL, `title` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)",
    "INSERT INTO `bookmarks_new` (`id`, `profileId`, `url`, `title`, `createdAt`) " +
        "SELECT `id`, '$DEFAULT_PROFILE_ID', `url`, `title`, `createdAt` FROM `bookmarks`",
    "DROP TABLE `bookmarks`",
    "ALTER TABLE `bookmarks_new` RENAME TO `bookmarks`",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_bookmarks_profileId_url` ON `bookmarks` (`profileId`, `url`)",
)

/** v2 → v3: yer imi klasörleri. */
internal val MIGRATION_2_3_SQL = listOf("ALTER TABLE `bookmarks` ADD COLUMN `folder` TEXT NOT NULL DEFAULT ''")

/** v3 → v4: parola yöneticisi. */
internal val MIGRATION_3_4_SQL = listOf(
    "CREATE TABLE IF NOT EXISTS `logins` (`guid` TEXT NOT NULL, `profileId` TEXT NOT NULL, `origin` TEXT NOT NULL, " +
        "`host` TEXT NOT NULL, `formActionOrigin` TEXT, `httpRealm` TEXT, `usernameField` TEXT NOT NULL, " +
        "`passwordField` TEXT NOT NULL, `username` TEXT NOT NULL, `password` TEXT NOT NULL, " +
        "`timesUsed` INTEGER NOT NULL, `timeCreated` INTEGER NOT NULL, `timeLastUsed` INTEGER NOT NULL, " +
        "`timePasswordChanged` INTEGER NOT NULL, PRIMARY KEY(`guid`))",
    "CREATE INDEX IF NOT EXISTS `index_logins_profileId_host` ON `logins` (`profileId`, `host`)",
)

/** v4 → v5: son kapatılan sekmeler. */
internal val MIGRATION_4_5_SQL = listOf(
    "CREATE TABLE IF NOT EXISTS `closed_tabs` (`tabId` TEXT NOT NULL, `profileId` TEXT NOT NULL, `url` TEXT NOT NULL, " +
        "`title` TEXT NOT NULL, `closedAt` INTEGER NOT NULL, PRIMARY KEY(`tabId`))",
    "CREATE INDEX IF NOT EXISTS `index_closed_tabs_profileId_closedAt` ON `closed_tabs` (`profileId`, `closedAt`)",
)

/** v5 → v6: formlara doldurulan adres ve kartlar, sayfalardaki vurgu ve notlar. */
internal val MIGRATION_5_6_SQL = listOf(
    "CREATE TABLE IF NOT EXISTS `form_entries` (`guid` TEXT NOT NULL, `profileId` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
        "`data` TEXT NOT NULL, `timesUsed` INTEGER NOT NULL, `timeCreated` INTEGER NOT NULL, `timeLastUsed` INTEGER NOT NULL, " +
        "PRIMARY KEY(`guid`))",
    "CREATE INDEX IF NOT EXISTS `index_form_entries_profileId_kind` ON `form_entries` (`profileId`, `kind`)",
    "CREATE TABLE IF NOT EXISTS `page_marks` (`id` TEXT NOT NULL, `profileId` TEXT NOT NULL, `page` TEXT NOT NULL, " +
        "`url` TEXT NOT NULL, `title` TEXT NOT NULL, `quote` TEXT NOT NULL, `before` TEXT NOT NULL, `after` TEXT NOT NULL, " +
        "`color` TEXT NOT NULL, `note` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
    "CREATE INDEX IF NOT EXISTS `index_page_marks_profileId_page` ON `page_marks` (`profileId`, `page`)",
)

/** v6 → v7: sayfaların verdiği aşırı uzun başlık ve adresler (Android böyle satırı okuyamaz, uygulama çökerdi). */
internal val MIGRATION_6_7_SQL = listOf(
    "UPDATE `history` SET `title` = substr(`title`, 1, 300) WHERE length(`title`) > 300",
    "DELETE FROM `history` WHERE length(`url`) > 8000",
    "UPDATE `closed_tabs` SET `title` = substr(`title`, 1, 300) WHERE length(`title`) > 300",
    "DELETE FROM `closed_tabs` WHERE length(`url`) > 8000",
    "UPDATE `bookmarks` SET `title` = substr(`title`, 1, 300) WHERE length(`title`) > 300",
)

/** Başlangıç sürümü → o sürümden bir sonrakine geçişin komutları. */
internal val MIGRATION_SQL: Map<Int, List<String>> = mapOf(
    1 to MIGRATION_1_2_SQL,
    2 to MIGRATION_2_3_SQL,
    3 to MIGRATION_3_4_SQL,
    4 to MIGRATION_4_5_SQL,
    5 to MIGRATION_5_6_SQL,
    6 to MIGRATION_6_7_SQL,
)
