package io.saasforge.app.credential.schema;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.jdbc.core.JdbcTemplate;
import javax.sql.DataSource;

/** PLATFORM schema contract, checked after migrations and before the application becomes ready. No business material is read. */
public final class CredentialSchemaGuard implements SmartInitializingSingleton {
    private final JdbcTemplate jdbc;
    public CredentialSchemaGuard(DataSource source) { jdbc = new JdbcTemplate(source); }
    @Override public void afterSingletonsInstantiated() {
        boolean ready = Boolean.TRUE.equals(jdbc.queryForObject("""
                select to_regclass('credential') is not null and to_regclass('credential_secret') is not null
                    and to_regclass('oauth_token_operation') is not null and to_regclass('credential_import_entry') is not null
                    and (select count(*) from information_schema.columns c
                        where c.table_schema=current_schema()
                          and c.table_name in ('credential','credential_version','credential_secret','credential_action')
                          and c.column_name='owner_scope' and c.is_nullable='NO' and c.column_default is null
                          and exists(select 1 from pg_constraint shape
                              where shape.conrelid=to_regclass(format('%I.%I', c.table_schema, c.table_name))
                                and shape.conname='ck_' || c.table_name || '_owner_shape'
                                and shape.contype='c' and shape.convalidated))=4
                    and not exists(select 1
                        from (values
                            ('credential_binding','owner_scope','NO'), ('credential_binding','app_id','YES'),
                            ('credential_binding','tenant_id','YES'), ('credential_binding','consumer_owner_scope','NO'),
                            ('credential_binding','consumer_app_id','YES'), ('credential_binding','consumer_tenant_id','YES'),
                            ('credential_binding','target_kind','NO'), ('credential_binding','target_identity','NO'),
                            ('credential_binding','target_origin','YES'), ('credential_binding','consumer_policy_revision','YES'),
                            ('credential_binding','security_configuration_digest','YES'),
                            ('credential_binding','fixed_material_version','YES'),
                            ('credential_use_log','owner_scope','NO'), ('credential_use_log','app_id','YES'),
                            ('credential_use_log','tenant_id','YES'), ('credential_use_log','consumer_owner_scope','NO'),
                            ('credential_use_log','consumer_app_id','YES'), ('credential_use_log','consumer_tenant_id','YES'),
                            ('credential_use_log','execution_scope','NO'), ('credential_use_log','source_app_id','YES'),
                            ('credential_use_log','execution_tenant_id','NO')
                        ) required(table_name, column_name, nullable)
                        where not exists(select 1 from information_schema.columns c
                            where c.table_schema=current_schema() and c.table_name=required.table_name
                              and c.column_name=required.column_name and c.is_nullable=required.nullable
                              and c.column_default is null))
                    and (select count(*) from pg_constraint
                        where contype='c' and convalidated and (
                            (conrelid=to_regclass('credential_binding') and conname in
                                ('ck_credential_binding_owner_shape','ck_credential_binding_consumer_owner_shape',
                                 'ck_credential_binding_owner_compatibility','ck_credential_binding_target_shape',
                                 'ck_credential_binding_policy_shape'))
                            or (conrelid=to_regclass('credential_use_log') and conname in
                                ('ck_credential_use_log_owner_shape','ck_credential_use_log_consumer_owner_shape',
                                 'ck_credential_use_log_execution_shape','ck_credential_use_log_execution_consumer'))))=9
                    and exists(select 1 from pg_constraint
                        where conrelid=to_regclass('credential_version') and conname='ck_credential_version_signing_algorithm'
                          and contype='c' and convalidated)
                    and (select count(*) from pg_index i join pg_class c on c.oid=i.indexrelid
                        where i.indrelid=to_regclass('credential_binding') and i.indisunique and i.indisvalid
                          and c.relname in ('uk_credential_active_consumer_binding','uk_credential_active_app_consumer_binding',
                                           'uk_credential_active_global_consumer_binding'))=3
                    and exists(select 1 from pg_trigger where tgrelid=to_regclass('credential_use_log')
                        and tgname='credential_use_log_immutable' and tgenabled in ('O','A') and tgtype=27
                        and tgfoid=to_regprocedure('credential_reject_history_change()'))
                    and not exists(select 1 from information_schema.columns where table_schema=current_schema()
                        and table_name='external_site_account' and column_name in
                        ('credential_ciphertext','credential_key_version','credential_version','verified_credential_version'))
                    and not exists(select 1 from information_schema.columns where table_schema=current_schema()
                        and table_name='http_endpoint_profile' and column_name='secret_ref')
                    and (select count(*) from information_schema.columns where table_schema=current_schema()
                        and table_name='external_site_account' and column_name in
                        ('credential_id','credential_binding_id','credential_binding_generation') and is_nullable='NO')=3
                    and exists(select 1 from pg_constraint where conrelid=to_regclass('external_site_account')
                        and conname='external_account_credential_identity')
                    and exists(select 1 from pg_constraint where conrelid=to_regclass('http_endpoint_profile')
                        and conname='http_profile_credential_reference')
                    and exists(select 1 from pg_constraint where conrelid=to_regclass('external_auth_challenge')
                        and conname='external_challenge_current_identity')
                """,Boolean.class));
        if (!ready) throw new IllegalStateException("CREDENTIAL_SCHEMA_CUTOVER_REQUIRED");
    }
}
