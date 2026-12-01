-- V4__performance_indexes.sql
-- Targeted composite indexes to eliminate full-table scans and filesorts on TiDB Cloud

-- Notifications: supports findByUserIdOrderByCreatedAtDesc & unread queries without filesort
CREATE INDEX idx_notif_user_created ON notifications (user_id, created_at DESC);

-- Announcements: supports STATEWIDE and COLLEGE announcement lookups ordered by published_at
CREATE INDEX idx_ann_scope_pub ON announcements (target_scope, published_at DESC);
CREATE INDEX idx_ann_college_pub ON announcements (college_id, published_at DESC);

-- Doubts: supports student doubt history sorted by created_at and subject lookups
CREATE INDEX idx_doubt_student_created ON doubts (student_id, created_at DESC);
CREATE INDEX idx_doubt_subject_created ON doubts (subject_code, created_at DESC);

-- Community: supports ordered posts & comments without filesort
CREATE INDEX idx_cp_comm_pin_created ON community_posts (community_id, is_pinned DESC, created_at DESC);
CREATE INDEX idx_cc_post_created ON community_comments (post_id, created_at ASC);
CREATE INDEX idx_comm_type_college ON communities (community_type, college_id);

-- Colleges & Branches: supports active college-branch batch join
CREATE INDEX idx_cb_college_active ON college_branches (college_id, is_active);

-- Senior Connect Chat: supports ordered message retrieval per room
CREATE INDEX idx_cm_room_sent ON chat_messages (room_id, sent_at ASC);

-- Students: supports targeted final-year (5SEM/6SEM) queries without scanning all 20k+ rows
CREATE INDEX idx_student_semester ON students (current_semester);
