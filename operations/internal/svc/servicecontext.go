// Code scaffolded by goctl. Safe to edit.
// goctl 1.11.0

package svc

import (
	"github.com/gja000/operations/operations/internal/config"
)

type ServiceContext struct {
	Config config.Config
}

func NewServiceContext(c config.Config) *ServiceContext {
	return &ServiceContext{
		Config: c,
	}
}
