# Copy these into GitHub: Settings > Secrets and variables > Actions > Variables.
output "AWS_REGION" {
  value = var.region
}

output "AWS_INSTANCE_ID" {
  value = aws_instance.server.id
}

output "AWS_ROLE_ARN" {
  value = aws_iam_role.github_deploy.arn
}

output "SITE_URL" {
  value = "https://${local.site_address}"
}
