output "region" {
  value = var.region
}

output "server_id" {
  value = aws_instance.server.id
}

output "server_ip" {
  description = "Point the api and admin A records here."
  value       = aws_eip.server.public_ip
}

output "api_repository" {
  value = aws_ecr_repository.app["property-api"].repository_url
}

output "admin_repository" {
  value = aws_ecr_repository.app["property-admin-web"].repository_url
}

output "dns_records" {
  description = "Add these at your DNS provider."
  value = concat(
    [for name in ["api", "admin"] : { type = "A", name = name, value = aws_eip.server.public_ip }],
    [for token in aws_sesv2_email_identity.domain.dkim_signing_attributes[0].tokens :
    { type = "CNAME", name = "${token}._domainkey", value = "${token}.dkim.amazonses.com" }],
  )
}
