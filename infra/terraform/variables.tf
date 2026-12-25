variable "region" {
  type    = string
  default = "eu-central-1"
}

variable "environment" {
  type        = string
  description = "Short environment name, used in resource names (for example prod or staging)."
  default     = "prod"
}

variable "vpc_cidr" {
  type    = string
  default = "10.20.0.0/16"
}

variable "certificate_arn" {
  type        = string
  description = "ACM certificate (in the same region) for the HTTPS listener. The site is only served over TLS."
}

variable "alarm_email" {
  type        = string
  description = "Address that receives CloudWatch alarm notifications (subscription must be confirmed)."
}

variable "allowed_origins" {
  type        = list(string)
  description = "Browser origins allowed by CORS, for example [\"https://erp.example.com\"]."
}

variable "image_tag" {
  type        = string
  description = "Tag of the backend and frontend images in ECR to deploy (the CI pipeline passes the git SHA)."
}

variable "backend_cpu" {
  type    = number
  default = 1024
}
variable "backend_memory" {
  type    = number
  default = 2048
}
variable "frontend_cpu" {
  type    = number
  default = 256
}
variable "frontend_memory" {
  type    = number
  default = 512
}

variable "desired_count" {
  type    = number
  default = 2
}

variable "db_instance_class" {
  type    = string
  default = "db.t4g.medium"
}
variable "db_allocated_storage" {
  type    = number
  default = 50
}
variable "db_multi_az" {
  type    = bool
  default = true
}
variable "db_backup_retention_days" {
  type    = number
  default = 14
}
variable "db_deletion_protection" {
  type    = bool
  default = true
}

variable "redis_node_type" {
  type    = string
  default = "cache.t4g.small"
}

variable "single_nat_gateway" {
  type        = bool
  default     = false
  description = "One NAT gateway instead of one per availability zone: cheaper, but an AZ outage then cuts outbound traffic."
}

variable "log_retention_days" {
  type    = number
  default = 90
}

# ---------- task size ----------
# Fargate accepts only fixed CPU/memory pairs; the containers' shares must fit inside these.
variable "task_cpu" {
  type    = number
  default = 2048
  validation {
    condition     = contains([256, 512, 1024, 2048, 4096, 8192, 16384], var.task_cpu)
    error_message = "task_cpu must be a Fargate CPU size: 256, 512, 1024, 2048, 4096, 8192 or 16384."
  }
}
variable "task_memory" {
  type        = number
  default     = 6144
  description = "MiB. For 2048 CPU: 4096-16384 in steps of 1024. ClamAV needs about 3 GiB of it."
  validation {
    condition     = var.task_memory == 512 || var.task_memory % 1024 == 0
    error_message = "task_memory must be a Fargate memory size (512 or a multiple of 1024 MiB)."
  }
}

# ---------- malware scanning of uploads (ClamAV sidecar) ----------
variable "enable_malware_scanning" {
  type    = bool
  default = true
}
variable "clamav_image" {
  type        = string
  default     = "clamav/clamav:stable"
  description = "Mirror it into ECR for production to avoid Docker Hub pull limits."
}
variable "clamav_cpu" {
  type    = number
  default = 512
}
variable "clamav_memory" {
  type    = number
  default = 3072
}

# ---------- e-mail ----------
variable "smtp_host" {
  type        = string
  default     = ""
  description = "SMTP relay (for example email-smtp.eu-central-1.amazonaws.com for SES). Empty: no e-mail is sent."
}
variable "smtp_port" {
  type    = number
  default = 587
}
variable "smtp_username" {
  type    = string
  default = ""
}
variable "smtp_password" {
  type      = string
  default   = ""
  sensitive = true
}
variable "mail_from" {
  type    = string
  default = "ORBIS <no-reply@example.com>"
}
variable "public_base_url" {
  type        = string
  default     = ""
  description = "Address of the web app used in e-mail links. Defaults to the first allowed origin."
}
