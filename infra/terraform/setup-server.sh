#!/bin/bash
# Runs once, when the server starts for the first time.
set -euxo pipefail

apt-get update
apt-get install -y docker.io docker-compose-v2
systemctl enable --now docker

# 2 GB of swap: a safety net for short memory peaks.
fallocate -l 2G /swapfile
chmod 600 /swapfile
mkswap /swapfile
swapon /swapfile
echo '/swapfile none swap sw 0 0' >> /etc/fstab

# The passwords are made here, on the server, so they never exist in Git, GitHub or Terraform's files.
set +x
mkdir -p /opt/taktpay/releases
umask 077
cat > /opt/taktpay/.env <<EOF
SITE_ADDRESS=${site_address}
DB_PASSWORD=$(openssl rand -hex 24)
BANK_WEBHOOK_SECRET=$(openssl rand -hex 32)
GRAFANA_PASSWORD=$(openssl rand -hex 12)
JWT_PRIVATE_KEY=$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -outform DER | base64 -w0)
TRACE_SAMPLING=0.2
GEMINI_API_KEY=
EOF
