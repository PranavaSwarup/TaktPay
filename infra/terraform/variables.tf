variable "region" {
  description = "AWS region. ap-south-1 is Mumbai."
  type        = string
  default     = "ap-south-1"
}

variable "instance_type" {
  description = "The whole stack needs about 6 GB of memory. m7i-flex.large has 8 GB and works on the AWS free plan."
  type        = string
  default     = "m7i-flex.large"
}

variable "github_repository" {
  description = "Who may deploy. Repositories created after 15 July 2026 identify themselves with owner@id/repo@id."
  type        = string
  default     = "PranavaSwarup@186476933/TaktPay@1507491609"
}

variable "domain" {
  description = "Your own domain, if you have one. Empty uses a free sslip.io name."
  type        = string
  default     = ""
}
