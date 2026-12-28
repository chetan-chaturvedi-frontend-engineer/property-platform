variable "domain" {
  description = "Domain you control, e.g. example.com. api. and admin. subdomains are used."
  type        = string
  validation {
    condition     = can(regex("^[a-z0-9-]+(\\.[a-z0-9-]+)+$", var.domain))
    error_message = "Give a bare domain such as example.com."
  }
}

variable "region" {
  type    = string
  default = "ap-south-1"
}

variable "instance_type" {
  description = "ARM64 instance type; the images are built for ARM."
  type        = string
  default     = "t4g.small"
}

variable "db_instance_class" {
  type    = string
  default = "db.t4g.micro"
}

variable "budget_email" {
  description = "Where to send the cost alert. Blank: no budget is created."
  type        = string
  default     = ""
}

variable "budget_usd" {
  type    = number
  default = 45
}
