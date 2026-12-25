terraform {
  required_version = ">= 1.6"
  required_providers {
    aws    = { source = "hashicorp/aws", version = "~> 5.80" }
    random = { source = "hashicorp/random", version = "~> 3.6" }
  }

  # Remote state is configured per environment, e.g.:
  #   terraform init -backend-config="bucket=<state-bucket>" -backend-config="key=orbis/prod.tfstate" \
  #     -backend-config="region=eu-central-1" -backend-config="dynamodb_table=<lock-table>" -backend-config="encrypt=true"
  backend "s3" {}
}

provider "aws" {
  region = var.region
  default_tags {
    tags = { Project = "orbis", Environment = var.environment, ManagedBy = "terraform" }
  }
}
