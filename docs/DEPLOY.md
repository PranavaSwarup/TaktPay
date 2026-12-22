# Deploying TaktPay to AWS

```
git push to main
   └─> GitHub Actions: tests ─> 8 Docker images ─> ghcr.io
          └─> AWS Systems Manager ─> EC2 server: scripts/deploy.sh
                 ├─ every service healthy  ─> done
                 └─ something unhealthy    ─> back to the previous version
```

The first two parts work as soon as the code is on GitHub. The deploy part stays off until you finish the
steps below, which take about 45 minutes.

## What it costs

Prices for Mumbai (`ap-south-1`), from AWS's price list in December 2026, before tax:

| Item | Price | Running all month | Stopped all month |
|---|---|---|---|
| `m7i-flex.large` server (2 CPUs, 8 GB) | $0.10075 per hour | $73.5 | $0 |
| 30 GB disk | $0.0912 per GB per month | $2.7 | $2.7 |
| Public IP address | $0.005 per hour | $3.7 | $3.7 |
| **Total** | | **about $80** | **about $6.4** |

- **New accounts get $100 in credits, plus up to $100 more** for small tasks in the console's "Explore AWS"
  box. The free plan lasts 6 months or until the credits run out. With $200 the server can run non-stop for
  about 2.5 months.
- **So stop the server when you aren't using it.** At 2 hours a day it costs about $12 a month.
- **When the free plan ends**, AWS closes access to the account unless you upgrade. Placements are in July
  2027, so either open the account in February or later, or plan to pay for the server during that month.
- **The smallest size that fits is 8 GB of memory.** Eight Java services plus Kafka need about 6 GB, so
  the well-known free `t3.micro` (1 GB) can't run this. On a paid account `t3a.large` also has 8 GB and costs
  about half, $0.0493 per hour.

Sources: [free plan](https://aws.amazon.com/free/faqs/),
[instance types it allows](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/ec2-free-tier-usage.html),
[IP address price](https://aws.amazon.com/vpc/pricing/).

## 1. Create the AWS account

1. Sign up at <https://aws.amazon.com/free> and choose the **free plan**. It needs a card.
2. Turn on two-factor login for the root user: click your name, then *Security credentials*, then *MFA*.
3. Make a warning for spending: search for *Budgets*, then *Create budget*, then *Zero spend budget*.
4. Create a user for daily work: *IAM*, then *Users*, then *Create user*, name `admin`, attach the policy
   `AdministratorAccess`. Open the user, then *Security credentials*, then *Create access key*, then
   *Command Line Interface*.

## 2. Install the tools on your laptop

- AWS CLI: <https://docs.aws.amazon.com/cli/latest/userguide/getting-started-install.html>
- Terraform: <https://developer.hashicorp.com/terraform/install>

```bash
aws configure        # paste the access key, region ap-south-1, output json
aws sts get-caller-identity   # shows your account number if it works
```

## 3. Create the server

```bash
cd infra/terraform
terraform init
terraform plan       # read what it will create
terraform apply      # type yes
```

It prints four values. Terraform also writes a `terraform.tfstate` file. Keep it: without it Terraform forgets
what it created. Git ignores it on purpose.

## 4. Connect GitHub

1. On GitHub open *Settings*, then *Secrets and variables*, then *Actions*, then the **Variables** tab. Add
   the four values from Terraform with the same names: `AWS_REGION`, `AWS_INSTANCE_ID`, `AWS_ROLE_ARN`, `SITE_URL`.
2. The server must be able to download the images. On your GitHub profile open *Packages*. For each of the
   eight `taktpay-...` packages open *Package settings*, then *Change visibility*, and choose **Public**.
   They exist after the first push to `main`.
3. Add one more variable, `DEPLOY_ENABLED`, with the value `true`.
4. Open the *Actions* tab, choose the latest run on `main`, and click *Re-run all jobs*.

When it is green, open the address in `SITE_URL`. There are no AWS keys in GitHub: the workflow gets a pass
that lasts an hour, and only the `main` branch of this repository can ask for it.

## 5. Add the Gemini key

```bash
aws ssm start-session --target <AWS_INSTANCE_ID>
sudo nano /opt/taktpay/.env      # fill in GEMINI_API_KEY=
sudo bash /opt/taktpay/app/scripts/deploy.sh $(sudo cat /opt/taktpay/current)
```

`start-session` needs the
[Session Manager plugin](https://docs.aws.amazon.com/systems-manager/latest/userguide/session-manager-working-with-install-plugin.html).
You can also open a session in the browser: *EC2*, select the server, *Connect*, *Session Manager*.

## Daily use

```bash
aws ec2 stop-instances  --instance-ids <AWS_INSTANCE_ID>
aws ec2 start-instances --instance-ids <AWS_INSTANCE_ID>   # ready after about 3 minutes, same address
```

Grafana isn't open to the internet. This makes it appear at <http://localhost:3000> on your laptop:

```bash
aws ssm start-session --target <AWS_INSTANCE_ID> --document-name AWS-StartPortForwardingSession \
  --parameters '{"portNumber":["3000"],"localPortNumber":["3000"]}'
```

The user is `admin` and the password is `GRAFANA_PASSWORD` in `/opt/taktpay/.env`.

To delete everything, including the data: `terraform destroy`.

## When something fails

| You see | Look at |
|---|---|
| `Not authorized to perform sts:AssumeRoleWithWebIdentity` | `github_repository` in `variables.tf`. It must contain the owner and repository ids, because the repository is newer than July 2026. |
| `InvalidInstanceId` | The server is stopped, or was created less than two minutes ago. |
| `denied` while pulling images | A package on GitHub is still private (step 4). |
| A service is unhealthy | On the server: `sudo docker logs taktpay-wallet-service-1` |

## What this setup doesn't have

Worth knowing before an interviewer asks:

- **One server is a single point of failure.** A real payment company would use several machines, with managed
  Postgres (RDS) and Kafka (MSK) that keep copies. That costs hundreds of dollars a month.
- **No database backups.** RDS would take them automatically.
- **A deploy causes a short pause** while each container restarts. Kubernetes or ECS would start the new copy
  first and only then stop the old one.
- **Rollback covers the code but not the database.** A migration has to work with the previous version too.
