// Package store 采集网关数据访问层。
//
// 约束（AGENTS.md §0.9 / §0.10 / §0.11 ⑧）：
//   - 本组表（ce_*）属主为采集网关，仅 Go 侧写入，Java 侧不得直连；
//   - 显式列名，禁止 SELECT *；
//   - 时间一律 UTC 写入；
//   - 方言差异集中在本包，业务层不得出现 SQL。
package store

import (
	"context"
	"database/sql"
	"errors"
	"time"

	"github.com/go-sql-driver/mysql"
)

var (
	// ErrNotFound 记录不存在
	ErrNotFound = errors.New("store: record not found")
	// ErrDuplicated 唯一约束冲突（幂等命中或防重放命中）
	ErrDuplicated = errors.New("store: duplicated key")
)

// Store 数据访问入口
type Store struct {
	db *sql.DB
}

// New 建立连接池。DSN 由环境变量注入，禁止写入配置文件。
func New(dsn string) (*Store, error) {
	db, err := sql.Open("mysql", dsn)
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(20)
	db.SetMaxIdleConns(10)
	db.SetConnMaxLifetime(time.Hour)

	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	if err := db.PingContext(ctx); err != nil {
		_ = db.Close()
		return nil, err
	}
	return &Store{db: db}, nil
}

// Close 释放连接池
func (s *Store) Close() error {
	return s.db.Close()
}

// Ping 健康检查
func (s *Store) Ping(ctx context.Context) error {
	return s.db.PingContext(ctx)
}

// isDuplicate 判定是否为唯一键冲突（MySQL 1062）。
//
// 坑：go-sql-driver/mysql 的 *mysql.MySQLError 只有 Number 字段、没有 Number() 方法，
// 用接口匹配会永远不命中，导致幂等冲突被当成系统异常抛出。
func isDuplicate(err error) bool {
	if err == nil {
		return false
	}
	var me *mysql.MySQLError
	if errors.As(err, &me) {
		return me.Number == errMySQLDuplicateEntry
	}
	return false
}

// errMySQLDuplicateEntry MySQL 唯一键冲突错误码
const errMySQLDuplicateEntry = 1062
