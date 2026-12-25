locals {
  backend_image   = "${aws_ecr_repository.app["backend"].repository_url}:${var.image_tag}"
  frontend_image  = "${aws_ecr_repository.app["frontend"].repository_url}:${var.image_tag}"
  public_base_url = var.public_base_url != "" ? var.public_base_url : var.allowed_origins[0]

  clamav_container = var.enable_malware_scanning ? [{
    name         = "clamav"
    image        = var.clamav_image
    essential    = true
    cpu          = var.clamav_cpu
    memory       = var.clamav_memory
    portMappings = [{ containerPort = 3310, protocol = "tcp" }]
    healthCheck = {
      command     = ["CMD", "clamdcheck.sh"]
      interval    = 30
      timeout     = 10
      retries     = 5
      startPeriod = 300
    }
    logConfiguration = {
      logDriver = "awslogs"
      options   = { "awslogs-group" = aws_cloudwatch_log_group.app.name, "awslogs-region" = var.region, "awslogs-stream-prefix" = "clamav" }
    }
  }] : []

  mail_environment = var.smtp_host == "" ? [] : [
    { name = "ORBIS_SMTP_HOST", value = var.smtp_host },
    { name = "ORBIS_SMTP_PORT", value = tostring(var.smtp_port) },
    { name = "ORBIS_SMTP_USER", value = var.smtp_username },
    { name = "ORBIS_MAIL_FROM", value = var.mail_from },
  ]
  mail_secrets = var.smtp_host == "" ? [] : [{ name = "ORBIS_SMTP_PASSWORD", valueFrom = aws_secretsmanager_secret.smtp_password[0].arn }]
}

resource "aws_ecs_cluster" "main" {
  name = local.name
  setting {
    name  = "containerInsights"
    value = "enabled"
  }
}

resource "aws_cloudwatch_log_group" "app" {
  name              = "/orbis/${var.environment}/app"
  retention_in_days = var.log_retention_days
}

# ---------- IAM ----------
data "aws_iam_policy_document" "ecs_assume" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ecs-tasks.amazonaws.com"]
    }
  }
}

# Used by ECS itself: pull images, write logs, read the secrets injected into the containers.
resource "aws_iam_role" "execution" {
  name               = "${local.name}-execution"
  assume_role_policy = data.aws_iam_policy_document.ecs_assume.json
}

resource "aws_iam_role_policy_attachment" "execution" {
  role       = aws_iam_role.execution.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy"
}

data "aws_iam_policy_document" "execution_secrets" {
  statement {
    actions = ["secretsmanager:GetSecretValue"]
    resources = concat([
      aws_secretsmanager_secret.jwt.arn,
      aws_secretsmanager_secret.data_key.arn,
      aws_secretsmanager_secret.redis_url.arn,
      aws_db_instance.main.master_user_secret[0].secret_arn,
    ], aws_secretsmanager_secret.smtp_password[*].arn)
  }
}

resource "aws_iam_role_policy" "execution_secrets" {
  role   = aws_iam_role.execution.id
  policy = data.aws_iam_policy_document.execution_secrets.json
}

# Used by the application code: only its own document bucket, nothing else.
resource "aws_iam_role" "task" {
  name               = "${local.name}-task"
  assume_role_policy = data.aws_iam_policy_document.ecs_assume.json
}

data "aws_iam_policy_document" "task" {
  statement {
    actions   = ["s3:GetObject", "s3:PutObject", "s3:DeleteObject"]
    resources = ["${aws_s3_bucket.documents.arn}/*"]
  }
  statement {
    actions   = ["s3:ListBucket"]
    resources = [aws_s3_bucket.documents.arn]
  }
}

resource "aws_iam_role_policy" "task" {
  role   = aws_iam_role.task.id
  policy = data.aws_iam_policy_document.task.json
}

# ---------- task: nginx (static UI + reverse proxy) and the backend share one network namespace ----------
resource "aws_ecs_task_definition" "app" {
  family                   = local.name
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  # Fargate only accepts fixed sizes, so the task size is explicit (a sum such as 1024 + 256 is rejected at deploy time).
  cpu                = var.task_cpu
  memory             = var.task_memory
  execution_role_arn = aws_iam_role.execution.arn
  task_role_arn      = aws_iam_role.task.arn

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "X86_64"
  }

  lifecycle {
    precondition {
      condition     = var.backend_cpu + var.frontend_cpu + (var.enable_malware_scanning ? var.clamav_cpu : 0) <= var.task_cpu
      error_message = "The containers' CPU shares exceed task_cpu."
    }
    precondition {
      condition     = var.backend_memory + var.frontend_memory + (var.enable_malware_scanning ? var.clamav_memory : 0) <= var.task_memory
      error_message = "The containers' memory exceeds task_memory."
    }
  }

  container_definitions = jsonencode(concat([
    {
      name         = "backend"
      image        = local.backend_image
      essential    = true
      cpu          = var.backend_cpu
      memory       = var.backend_memory
      portMappings = [{ containerPort = 8080, protocol = "tcp" }]
      environment = concat([
        { name = "SPRING_PROFILES_ACTIVE", value = "prod" },
        { name = "SPRING_DATASOURCE_URL", value = "jdbc:postgresql://${aws_db_instance.main.address}:5432/orbis?sslmode=require" },
        { name = "ORBIS_COOKIE_SECURE", value = "true" },
        { name = "ORBIS_ALLOWED_ORIGINS", value = join(",", var.allowed_origins) },
        { name = "ORBIS_RATE_LIMIT_STORE", value = "redis" },
        { name = "ORBIS_STORAGE_BUCKET", value = aws_s3_bucket.documents.bucket },
        { name = "ORBIS_STORAGE_REGION", value = var.region },
        # No endpoint and no static keys: the AWS SDK uses the task role.
        { name = "ORBIS_PUBLIC_BASE_URL", value = local.public_base_url },
        # The sidecar shares the task's network namespace.
        { name = "ORBIS_CLAMAV_HOST", value = var.enable_malware_scanning ? "127.0.0.1" : "" },
      ], local.mail_environment)
      secrets = concat([
        { name = "POSTGRES_USER", valueFrom = "${aws_db_instance.main.master_user_secret[0].secret_arn}:username::" },
        { name = "POSTGRES_PASSWORD", valueFrom = "${aws_db_instance.main.master_user_secret[0].secret_arn}:password::" },
        { name = "ORBIS_JWT_SECRET", valueFrom = aws_secretsmanager_secret.jwt.arn },
        { name = "ORBIS_DATA_KEY", valueFrom = aws_secretsmanager_secret.data_key.arn },
        { name = "REDIS_URL", valueFrom = aws_secretsmanager_secret.redis_url.arn },
      ], local.mail_secrets)
      healthCheck = {
        command     = ["CMD-SHELL", "wget -qO- http://127.0.0.1:8080/actuator/health/liveness || exit 1"]
        interval    = 15
        timeout     = 5
        retries     = 5
        startPeriod = 60
      }
      readonlyRootFilesystem = false # Spring Boot and the JVM write to /tmp
      logConfiguration = {
        logDriver = "awslogs"
        options   = { "awslogs-group" = aws_cloudwatch_log_group.app.name, "awslogs-region" = var.region, "awslogs-stream-prefix" = "backend" }
      }
    },
    {
      name         = "frontend"
      image        = local.frontend_image
      essential    = true
      cpu          = var.frontend_cpu
      memory       = var.frontend_memory
      portMappings = [{ containerPort = 80, protocol = "tcp" }]
      environment  = [{ name = "BACKEND_URL", value = "http://127.0.0.1:8080" }]
      dependsOn    = [{ containerName = "backend", condition = "HEALTHY" }]
      logConfiguration = {
        logDriver = "awslogs"
        options   = { "awslogs-group" = aws_cloudwatch_log_group.app.name, "awslogs-region" = var.region, "awslogs-stream-prefix" = "frontend" }
      }
    },
  ], local.clamav_container))
}

# ---------- load balancer ----------
resource "aws_lb" "main" {
  name                       = local.name
  load_balancer_type         = "application"
  subnets                    = aws_subnet.public[*].id
  security_groups            = [aws_security_group.alb.id]
  drop_invalid_header_fields = true
  enable_deletion_protection = var.db_deletion_protection
}

resource "aws_lb_target_group" "app" {
  name                 = local.name
  port                 = 80
  protocol             = "HTTP"
  target_type          = "ip"
  vpc_id               = aws_vpc.main.id
  deregistration_delay = 30
  health_check {
    path                = "/actuator/health"
    matcher             = "200"
    interval            = 15
    timeout             = 5
    healthy_threshold   = 2
    unhealthy_threshold = 3
  }
}

resource "aws_lb_listener" "http" {
  load_balancer_arn = aws_lb.main.arn
  port              = 80
  protocol          = "HTTP"
  default_action {
    type = "redirect"
    redirect {
      port        = "443"
      protocol    = "HTTPS"
      status_code = "HTTP_301"
    }
  }
}

resource "aws_lb_listener" "https" {
  load_balancer_arn = aws_lb.main.arn
  port              = 443
  protocol          = "HTTPS"
  ssl_policy        = "ELBSecurityPolicy-TLS13-1-2-2021-06"
  certificate_arn   = var.certificate_arn
  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.app.arn
  }
}

resource "aws_ecs_service" "app" {
  name                               = "app"
  cluster                            = aws_ecs_cluster.main.id
  task_definition                    = aws_ecs_task_definition.app.arn
  desired_count                      = var.desired_count
  launch_type                        = "FARGATE"
  health_check_grace_period_seconds  = 120
  deployment_minimum_healthy_percent = 100
  deployment_maximum_percent         = 200
  enable_execute_command             = false

  deployment_circuit_breaker {
    enable   = true
    rollback = true # a bad release rolls itself back
  }

  network_configuration {
    subnets          = aws_subnet.private[*].id
    security_groups  = [aws_security_group.app.id]
    assign_public_ip = false
  }

  load_balancer {
    target_group_arn = aws_lb_target_group.app.arn
    container_name   = "frontend"
    container_port   = 80
  }

  depends_on = [aws_lb_listener.https]
  lifecycle { ignore_changes = [desired_count] } # owned by autoscaling
}

resource "aws_appautoscaling_target" "app" {
  service_namespace  = "ecs"
  resource_id        = "service/${aws_ecs_cluster.main.name}/${aws_ecs_service.app.name}"
  scalable_dimension = "ecs:service:DesiredCount"
  min_capacity       = var.desired_count
  max_capacity       = var.desired_count * 4
}

resource "aws_appautoscaling_policy" "cpu" {
  name               = "${local.name}-cpu"
  policy_type        = "TargetTrackingScaling"
  service_namespace  = aws_appautoscaling_target.app.service_namespace
  resource_id        = aws_appautoscaling_target.app.resource_id
  scalable_dimension = aws_appautoscaling_target.app.scalable_dimension
  target_tracking_scaling_policy_configuration {
    target_value       = 60
    scale_in_cooldown  = 300
    scale_out_cooldown = 60
    predefined_metric_specification { predefined_metric_type = "ECSServiceAverageCPUUtilization" }
  }
}
