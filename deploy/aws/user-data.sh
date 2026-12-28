#!/bin/bash
# Runs once, when the server is first created.
set -euxo pipefail
export DEBIAN_FRONTEND=noninteractive
apt-get update
apt-get install -y docker.io docker-compose-v2
snap install aws-cli --classic
# 2 GB of memory is enough to run the services; swap absorbs short peaks.
fallocate -l 2G /swapfile
chmod 600 /swapfile
mkswap /swapfile
swapon /swapfile
echo '/swapfile none swap sw 0 0' >> /etc/fstab
mkdir -p /opt/property
chmod 700 /opt/property
