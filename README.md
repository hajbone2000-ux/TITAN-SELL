# TITAN SELL

Paper 26.2 / Java 25 sell and worth plugin.

## Build

Requires JDK 25 and Gradle 8.14+ (or a Gradle release supporting Java 25):

```bash
gradle clean build
```

Output: `build/libs/TITAN-SELL-1.0.0.jar`.

## Install

1. Install Vault and an economy provider (for example EssentialsX Economy).
2. Copy the JAR into the Paper server `plugins/` folder.
3. Restart the server and edit `plugins/TITAN-SELL/*.yml` as needed.
4. Run `/sell reload` after editing price/configuration files.

## Commands

- `/sell` — preview sellable inventory and confirm a bulk sale.
- `/sell all` or `/sell inventory` — bulk sale.
- `/sell hand` — sell the held stack with confirmation.
- `/sell worth` or `/worth` — browse material base prices.
- `/sell price <material>` — show base price.
- `/sell setprice <material> <price>` — admin price override.
- `/sell enchantprice <enchantment> <level> <price>` — admin enchantment override.
- `/sell reload` — reload configuration and prices.

All item material prices are generated from the Paper Material registry at first startup and persisted in `prices.yml`. Registered enchantments are likewise populated in `enchantments.yml`; levels above the vanilla maximum are extrapolated from the highest configured level.

Vault and an economy provider are required for payouts. No economy provider is bundled.
